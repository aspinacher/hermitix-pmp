package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * S3 兼容对象存储的文件后端（**不引 SDK**，自己按 AWS SigV4 签名）。
 *
 * <p>用于**多实例部署共享上传文件**：压测脚本、参数化数据、扩展包等放对象存储后，
 * 任意实例都能取到，不再受"文件只在某台机器磁盘上"的限制。已在 RustFS 上验证，
 * MinIO / 云厂商 S3 同理（协议一致）。</p>
 *
 * <p>只用到 PUT / GET / DELETE 三个操作，因此手写签名比引入 AWS SDK（十几 MB）划算得多。
 * 依 `S3_PATH_STYLE` 决定寻址方式——自建对象存储一般用 path-style。</p>
 *
 * @author aspinacher
 * @since 2026-10-05
 */
public class S3FileStore implements FileStore {

    private static final Logger log = LoggerFactory.getLogger(S3FileStore.class);

    private static final String SERVICE = "s3";
    private static final DateTimeFormatter AMZ_DATE =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DATE_STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    private final String endpoint;
    private final String bucket;
    private final String region;
    private final String accessKey;
    private final String secretKey;
    private final boolean pathStyle;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public S3FileStore(PlatformConfig config) {
        this(StorageSettings.of(config));
    }

    public S3FileStore(StorageSettings settings) {
        this.endpoint = (settings.s3Endpoint() == null ? "" : settings.s3Endpoint()).replaceAll("/+$", "");
        this.bucket = settings.s3Bucket();
        this.region = settings.s3Region() == null || settings.s3Region().isEmpty() ? "us-east-1" : settings.s3Region();
        this.accessKey = settings.s3AccessKey();
        this.secretKey = settings.s3SecretKey();
        this.pathStyle = settings.s3PathStyle();
        if (endpoint.isEmpty() || bucket == null || accessKey == null || secretKey == null) {
            throw new IllegalStateException(
                    "启用 S3 文件存储需要 S3_ENDPOINT / S3_BUCKET / S3_ACCESS_KEY / S3_SECRET_KEY");
        }
        ensureBucket();
    }

    @Override
    public String backend() {
        return "s3";
    }

    /** 预签名有效期上限（秒）：别签太长——URL 泄露窗口越大越危险。 */
    private static final long MAX_PRESIGN_TTL = 3600;

    @Override
    public String presignGet(String key, long ttlSeconds) {
        return presignGet(key, ttlSeconds, Instant.now());
    }

    /**
     * 生成 SigV4 **查询参数式**预签名 GET URL（{@code now} 可注入以便单测）。
     *
     * <p>与 {@link #send} 的**请求头**签名不同：预签名把凭证放进查询串、载荷哈希用 {@code UNSIGNED-PAYLOAD}，
     * 于是拿着 URL 的人无需再带任何头即可**直连对象存储**下载。</p>
     */
    String presignGet(String key, long ttlSeconds, Instant now) {
        if (key == null || key.isEmpty()) {
            return null;
        }
        long ttl = Math.max(1, Math.min(ttlSeconds, MAX_PRESIGN_TTL));
        String amzDate = AMZ_DATE.format(now);
        String dateStamp = DATE_STAMP.format(now);
        String host = URI.create(endpoint).getAuthority();
        // 虚拟主机寻址时，签名的 Host 必须含桶名（否则与真实请求的 Host 不符、签名校验不过）
        String signHost = pathStyle ? host : bucket + "." + host;
        String canonicalUri = pathStyle ? "/".concat(bucket) : "/";
        canonicalUri = canonicalUri.concat("/").concat(uriEncodePath(key));
        String scope = dateStamp + "/" + region + "/" + SERVICE + "/aws4_request";

        // 查询参数按名字典序；值按 AWS 口径 URI 编码（Credential 里的 `/` 要编成 %2F）
        String query = "X-Amz-Algorithm=AWS4-HMAC-SHA256"
                + "&X-Amz-Credential=" + uriEncode(accessKey + "/" + scope)
                + "&X-Amz-Date=" + amzDate
                + "&X-Amz-Expires=" + ttl
                + "&X-Amz-SignedHeaders=host";
        String canonicalHeaders = "host:" + signHost + "\n";
        String canonicalRequest = "GET\n" + canonicalUri + "\n" + query + "\n"
                + canonicalHeaders + "\n" + "host" + "\n" + "UNSIGNED-PAYLOAD";
        String stringToSign = "AWS4-HMAC-SHA256\n" + amzDate + "\n" + scope + "\n"
                + hex(sha256(canonicalRequest.getBytes(StandardCharsets.UTF_8)));
        String signature = hex(hmac(signingKey(dateStamp), stringToSign));

        String base = pathStyle
                ? endpoint + canonicalUri
                : endpoint.replace("://", "://" + bucket + ".") + "/" + uriEncodePath(key);
        return base + "?" + query + "&X-Amz-Signature=" + signature;
    }

    @Override
    public String save(String namespace, String filename, byte[] content) {
        if (content == null || content.length == 0) {
            throw ApiException.invalid("文件内容为空");
        }
        String key = LocalFileStore.buildKey(namespace, filename);
        HttpResponse<byte[]> response = send("PUT", key, content);
        if (response.statusCode() / 100 != 2) {
            throw ApiException.business(
                    "上传到对象存储失败：HTTP " + response.statusCode() + " " + errorText(response));
        }
        return key;
    }

    @Override
    public byte[] read(String key) {
        HttpResponse<byte[]> response = send("GET", key, null);
        if (response.statusCode() == 404) {
            throw ApiException.notFound("文件不存在");
        }
        if (response.statusCode() / 100 != 2) {
            throw ApiException.business(
                    "读取对象存储失败：HTTP " + response.statusCode() + " " + errorText(response));
        }
        return response.body();
    }

    @Override
    public void delete(String key) {
        if (key == null || key.isEmpty()) {
            return;
        }
        HttpResponse<byte[]> response = send("DELETE", key, null);
        // 删不存在的对象不算错（S3 语义：DELETE 幂等）
        if (response.statusCode() / 100 != 2 && response.statusCode() != 404) {
            throw ApiException.business("删除对象存储文件失败：HTTP " + response.statusCode());
        }
    }

    /**
     * **凭据自检**（S-170）：打一次轻量的真实请求，判断凭据到底对不对。
     *
     * <p>为什么不用 {@link #ensureBucket()} 的结论：那个方法把 2xx 与 409 之外的状态**一律降级成 warn**
     * （含 403），而「凭据错」与「桶已存在」「权限受限」的处置完全不同——
     * 前者只有改 `storage.s3.accessKey` / `secretKey` 才行。这里是同一类请求，但把结论**交出来**，
     * 让调用方能据此拒绝启用，而不是只留一行日志。</p>
     *
     * <p>只判 401/403 为「凭据不对」：其余（超时 / 5xx / 桶权限）是**环境或网络问题**，
     * 配置可能完全正确，据此拒绝启用会误伤。</p>
     */
    @Override
    public String probe() {
        try {
            HttpResponse<byte[]> response = send("PUT", null, new byte[0]);
            int status = response.statusCode();
            if (isCredentialRefusal(status)) {
                return "对象存储拒绝访问（HTTP " + status + "）——通常是 accessKey/secretKey 不对："
                        + "去「系统设置 → 基础配置」核对 storage.s3.accessKey / storage.s3.secretKey"
                        + "（桶名 " + bucket + " 也拼在签名里，顺手核对）";
            }
            return null;
        } catch (Exception ex) {
            // 连不上／超时不算「凭据不对」——配置可能没错，是环境问题。放行，让真实读写去报。
            return null;
        }
    }

    /**
     * 桶不存在就建一个；失败只告警，不拦启动（可能桶已存在或权限受限）。
     *
     * <p>**凭据类失败要单独说清**（S-170 的教训）：2026-11-01 的事故里 `storage.s3.accessKey` 被写成
     * 平台登录名 `admin`，rustfs 回 `InvalidAccessKeyId`（HTTP 403）——而这句原来把 403 和
     * 「桶已存在」「权限受限」混在同一档 warn 里，读者看不出该去查凭据，于是故障一直藏着到首次上传才炸。
     * 401/403 属于**签名或密钥不对**，修桶权限或换 endpoint 都不管用，只有改凭据才行——
     * 所以它必须是 ERROR 且点名键名与去处（`系统设置 → 基础配置`）。</p>
     */
    private void ensureBucket() {
        try {
            HttpResponse<byte[]> response = send("PUT", null, new byte[0]);
            int status = response.statusCode();
            if (isCredentialRefusal(status)) {
                log.error("对象存储**拒绝访问**（HTTP {}）——通常是 accessKey/secretKey 不对（S-170）："
                                + "去「系统设置 → 基础配置」核对 storage.s3.accessKey / storage.s3.secretKey；"
                                + "桶名也拼在签名里，顺手核对 storage.s3.bucket（{}）",
                        status, bucket);
            } else if (status / 100 != 2 && status != 409) {
                log.warn("创建桶失败（可能已存在或无权限）：{} -> HTTP {}", bucket, status);
            } else {
                log.info("对象存储就绪：{}（桶 {}，path-style={}）", endpoint, bucket, pathStyle);
            }
        } catch (Exception ex) {
            log.warn("对象存储不可用（将在首次读写时报错）：{} -> {}", endpoint, ex.getMessage());
        }
    }

    /**
     * 是否「凭据 / 签名不对」这一类拒绝。
     *
     * <p>**抽成纯方法**是为了可单测：这条判据是 S-170 的教训本身（403 必须与 409 / 其它 5xx 区分开），
     * 不该埋在一串日志分支里没法验证。S3 规范里 401 = 未认证、403 = 签名无效或无权访问该桶。</p>
     */
    static boolean isCredentialRefusal(int status) {
        return status == 401 || status == 403;
    }

    /** 发一个签名请求；key 为 null 表示操作桶本身。 */
    private HttpResponse<byte[]> send(String method, String key, byte[] body) {
        Instant now = Instant.now();
        String amzDate = AMZ_DATE.format(now);
        String dateStamp = DATE_STAMP.format(now);
        String payloadHash = hex(sha256(body == null ? new byte[0] : body));
        String host = URI.create(endpoint).getAuthority();
        String canonicalUri = pathStyle ? "/".concat(bucket) : "/";
        boolean hasKey = key != null && !key.isEmpty();
        if (hasKey) {
            canonicalUri = canonicalUri.concat("/").concat(uriEncodePath(key));
        }
        if (!pathStyle) {
            possibleVirtualHostWarning();
        }

        String canonicalHeaders = "host:" + host + "\nx-amz-content-sha256:" + payloadHash
                + "\nx-amz-date:" + amzDate + "\n";
        String signedHeaders = "host;x-amz-content-sha256;x-amz-date";
        String canonicalRequest = method + "\n" + canonicalUri + "\n\n" + canonicalHeaders + "\n"
                + signedHeaders + "\n" + payloadHash;
        String scope = dateStamp + "/" + region + "/" + SERVICE + "/aws4_request";
        String stringToSign = "AWS4-HMAC-SHA256\n" + amzDate + "\n" + scope + "\n"
                + hex(sha256(canonicalRequest.getBytes(StandardCharsets.UTF_8)));
        String signature = hex(hmac(signingKey(dateStamp), stringToSign));
        String authorization = "AWS4-HMAC-SHA256 Credential=" + accessKey + "/" + scope + ", "
                + "SignedHeaders=" + signedHeaders + ", Signature=" + signature;

        String url = pathStyle
                ? endpoint + canonicalUri
                : endpoint.replace("://", "://" + bucket + ".") + (hasKey ? "/" + uriEncodePath(key) : "/");
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("x-amz-date", amzDate)
                .header("x-amz-content-sha256", payloadHash)
                .header("Authorization", authorization)
                .method(method, body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("对象存储请求被中断：" + ex.getMessage(), ex);
        } catch (IOException ex) {
            throw new IllegalStateException("对象存储请求失败：" + ex.getMessage(), ex);
        }
    }

    private void possibleVirtualHostWarning() {
        // 只在虚拟主机寻址时提示一句：DNS 要能把 <bucket>.<host> 解析到同一处
        log.info("使用 virtual-host 寻址，请确保 DNS 能把 {}.{} 解析到对象存储", bucket,
                URI.create(endpoint).getAuthority());
    }

    private byte[] signingKey(String dateStamp) {
        byte[] kDate = hmac(("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8), dateStamp);
        byte[] kRegion = hmac(kDate, region);
        byte[] kService = hmac(kRegion, SERVICE);
        return hmac(kService, "aws4_request");
    }

    private static String errorText(HttpResponse<byte[]> response) {
        try {
            String text = new String(response.body(), StandardCharsets.UTF_8);
            return text.length() <= 300 ? text : text.substring(0, 300);
        } catch (Exception ignored) {
            return "";
        }
    }

    private static byte[] hmac(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new IllegalStateException("HMAC 计算失败：" + ex.getMessage(), ex);
        }
    }

    private static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 不可用", ex);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            out.append(String.format("%02x", b & 0xFF));
        }
        return out.toString();
    }

    /** 路径按段做 URI 编码（保留分隔符 `/`）。 */
    private static String uriEncodePath(String path) {
        String[] parts = path.split("/", -1);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                out.append('/');
            }
            out.append(uriEncode(parts[i]));
        }
        return out.toString();
    }

    /** AWS 口径的 URI 编码：unreserved 之外全部百分号编码。 */
    private static String uriEncode(String value) {
        StringBuilder out = new StringBuilder();
        for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
            int code = b & 0xFF;
            char ch = (char) code;
            if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9')
                    || ch == '-' || ch == '_' || ch == '.' || ch == '~') {
                out.append(ch);
            } else {
                out.append(String.format("%%%02X", code));
            }
        }
        return out.toString();
    }
}
