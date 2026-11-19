package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 通知渠道的**真实投递**（H-9）：把一条消息发出去，并把结局（SUCCESS / FAILED / PENDING）回给调用方。
 *
 * <p>目前已接入 **WEBHOOK**：POST JSON 到渠道配置的 `url`，可选签名——</p>
 * <ul>
 *   <li>`sign=NONE`（默认）：带 `secret` 时加通用 HMAC 头——`X-Hermitix-Orbit-Timestamp` +
 *       `X-Hermitix-Orbit-Signature: sha256=hex(hmacSHA256(secret, timestamp + "\n" + body))`；</li>
 *   <li>`sign=DINGTALK`：按钉钉群机器人的**加签**规则在 URL 上追加
 *       `&timestamp=<毫秒>&sign=<urlEncode(base64(hmacSHA256(secret, ts+"\n"+secret)))>`，
 *       正文用 `{"msgtype":"text","text":{"content":…}}`。</li>
 * </ul>
 *
 * <p>**重试**：失败（非 2xx / 异常 / 钉钉 `errcode != 0`）重试 {@link #MAX_ATTEMPTS}-1 次，指数退避。
 * **限流**：同一渠道两次投递之间至少间隔配置的 `minIntervalMs`（默认 0 = 不限），不足则该次请求**等待**补足。</p>
 *
 * <p>**EMAIL**：走 {@link SmtpMail} 真发（渠道配置 + 平台 `notify.smtp.*` 合成 SMTP 参数）；
 * **没配 host 返回 PENDING**（还没接，不算失败），配了才落 SUCCESS / FAILED。</p>
 *
 * <p>本进程内的 HttpClient 是 JDK 自带（插件不引新依赖）。投递在**调用线程**内同步完成——
 * 缺陷通知（{@link DefectNotifyHandler}）走的是发布事件的同步路径，故超时与重试都取的保守值。</p>
 */
final class Notifier {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_ATTEMPTS = 3;
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /** 每渠道最近一次投递时刻（毫秒），用于 `minIntervalMs` 限流。 */
    private static final Map<Long, Long> LAST_SENT = new java.util.concurrent.ConcurrentHashMap<>();

    private Notifier() {
    }

    /** 投递结局：status ∈ SUCCESS / FAILED / PENDING；detail 是给人看的说明（含尝试次数）。 */
    record Result(String status, String detail) {
    }

    /**
     * 按渠道配置投递一条消息。
     *
     * @param channelId 渠道 id（限流用；未知传 0）
     * @param type      EMAIL / WEBHOOK
     * @param configJson 渠道配置的**原始** JSON 字符串（未掩码）
     * @param message   消息正文
     */
    static Result send(ScriptContext ctx, long channelId, String type, String configJson, String message) {
        Map<String, Object> config = parse(configJson);
        if ("EMAIL".equalsIgnoreCase(type)) {
            return sendEmail(ctx, config, message);
        }
        if (!"WEBHOOK".equalsIgnoreCase(type)) {
            return new Result("FAILED", "不支持的渠道类型：" + type);
        }
        String url = text(config.get("url"));
        if (url == null) {
            return new Result("FAILED", "Webhook 未配置 url");
        }
        throttle(channelId, config);

        String sign = text(config.get("sign"));
        String secret = text(config.get("secret"));
        boolean dingtalk = "DINGTALK".equalsIgnoreCase(sign);
        String body = dingtalk
                ? JSON.writeValueAsString(Map.of("msgtype", "text", "text", Map.of("content", message)))
                : JSON.writeValueAsString(Map.of("message", message, "source", "hermitix-orbit"));
        String targetUrl = dingtalk ? dingtalkSignedUrl(url, secret) : url;

        String lastDetail = "";
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            Result result = attempt(targetUrl, body, secret, dingtalk, attempt);
            if ("SUCCESS".equals(result.status())) {
                return result;
            }
            lastDetail = result.detail();
            if (attempt < MAX_ATTEMPTS) {
                sleep(200L * attempt);   // 指数退避
            }
        }
        return new Result("FAILED", lastDetail + "（已尝试 " + MAX_ATTEMPTS + " 次）");
    }

    /**
     * 邮件（H-9）：渠道配置 + 平台 `notify.smtp.*` 合成 SMTP 参数，走 {@link SmtpMail} 真发。
     *
     * <p>**没配 host 就 PENDING**（不是失败）——SMTP 属于部署期基础设施，没配说明「还没接」，
     * 不该每次通知都记一条 FAILED 噪声；配了才真发，成不成落 SUCCESS / FAILED。</p>
     */
    private static Result sendEmail(ScriptContext ctx, Map<String, Object> config, String message) {
        String host = first(text(config.get("host")), configValue(ctx, "notify.smtp.host"));
        // **判空要按 blank，不能按 null**：配置系统把「在设置页清空」存成**空串**（不是删除键），
        // 于是从库里读回来的 host 是 ""。只判 null 会漏掉这种情况，放行到 SmtpMail 后由它兜住、
        // 记成 FAILED——把「还没接 SMTP」（设计语义 PENDING）变成一条失败噪音。
        // 判断只在这一处（SmtpMail 的 host 分支降为防御），避免两处口径再次分叉。
        if (host == null || host.isBlank()) {
            return new Result("PENDING", "未配置 SMTP（notify.smtp.host）：仅落记录，未发信");
        }
        Map<String, String> smtp = new LinkedHashMap<>();
        smtp.put("host", host);
        smtp.put("port", first(text(config.get("port")), configValue(ctx, "notify.smtp.port")));
        smtp.put("username", first(text(config.get("username")), configValue(ctx, "notify.smtp.username")));
        smtp.put("password", first(text(config.get("password")), configValue(ctx, "notify.smtp.password")));
        smtp.put("ssl", text(config.get("ssl")));

        List<String> recipients = recipients(config.get("to"));
        String subject = first(text(config.get("subject")), "Hermitix 通知");
        SmtpMail.Result result = SmtpMail.send(smtp, text(config.get("from")), recipients, subject, message);
        return new Result(result.ok() ? "SUCCESS" : "FAILED", result.detail());
    }

    /** 收件人：数组或逗号分隔字符串都收。 */
    private static List<String> recipients(Object raw) {
        List<String> out = new java.util.ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item != null && !item.toString().isBlank()) {
                    out.add(item.toString().trim());
                }
            }
        } else if (raw != null && !raw.toString().isBlank()) {
            for (String item : raw.toString().split("\\s*,\\s*")) {
                if (!item.isBlank()) {
                    out.add(item.trim());
                }
            }
        }
        return out;
    }

    /** 读 `sys_config` 里的一项（通知插件的邮件出口回落到平台基础配置）。 */
    private static String configValue(ScriptContext ctx, String key) {
        Map<String, Object> row = ctx.db.one(
                ctx.sql("notification.notifier.configValue"), List.of(key));
        return row == null || row.get("value") == null ? null : row.get("value").toString();
    }

    private static String first(String preferred, String fallback) {
        return preferred != null ? preferred : fallback;
    }

    /** 单次投递。 */
    private static Result attempt(String url, String body, String secret, boolean dingtalk, int attempt) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .timeout(REQUEST_TIMEOUT)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        if (secret != null && !dingtalk) {
            long timestamp = System.currentTimeMillis();
            builder.header("X-Hermitix-Orbit-Timestamp", String.valueOf(timestamp));
            builder.header("X-Hermitix-Orbit-Signature", "sha256=" + hex(hmacBytes(secret, timestamp + "\n" + body)));
        }
        try {
            HttpResponse<String> response = CLIENT.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                return new Result("FAILED", "HTTP " + status + "：" + clip(response.body()));
            }
            // 钉钉：HTTP 200 也可能是业务失败（errcode != 0）
            if (dingtalk && response.body() != null && response.body().contains("\"errcode\"")) {
                Map<String, Object> parsed = parse(response.body());
                Object errcode = parsed.get("errcode");
                if (errcode != null && !"0".equals(String.valueOf(errcode))) {
                    return new Result("FAILED", "钉钉 errcode=" + errcode + "：" + clip(response.body()));
                }
            }
            return new Result("SUCCESS", "HTTP " + status + "（第 " + attempt + " 次）");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new Result("FAILED", "投递被中断");
        } catch (Exception error) {
            return new Result("FAILED", error.getClass().getSimpleName()
                    + (error.getMessage() == null ? "" : "：" + error.getMessage()));
        }
    }

    /** 钉钉加签：`&timestamp=<ms>&sign=<urlEncode(base64(hmacSHA256(secret, ts+"\n"+secret)))>`。 */
    private static String dingtalkSignedUrl(String url, String secret) {
        if (secret == null) {
            return url;
        }
        long timestamp = System.currentTimeMillis();
        String stringToSign = timestamp + "\n" + secret;
        String sign = URLEncoder.encode(
                Base64.getEncoder().encodeToString(hmacBytes(secret, stringToSign)), StandardCharsets.UTF_8);
        return url + (url.contains("?") ? "&" : "?") + "timestamp=" + timestamp + "&sign=" + sign;
    }

    /** 限流：同渠道两次投递至少间隔 `minIntervalMs`（默认 0），不足则等待补足。 */
    private static void throttle(long channelId, Map<String, Object> config) {
        long interval = longValue(config.get("minIntervalMs"));
        if (interval <= 0 || channelId <= 0) {
            return;
        }
        long now = System.currentTimeMillis();
        Long previous = LAST_SENT.get(channelId);
        if (previous != null) {
            long wait = interval - (now - previous);
            if (wait > 0) {
                sleep(wait);
            }
        }
        LAST_SENT.put(channelId, System.currentTimeMillis());
    }

    private static byte[] hmacBytes(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception error) {
            throw new IllegalStateException("计算签名失败：" + error.getMessage(), error);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            builder.append(Character.forDigit((value >> 4) & 0xF, 16)).append(Character.forDigit(value & 0xF, 16));
        }
        return builder.toString();
    }

    private static Map<String, Object> parse(String json) {
        if (json == null || json.trim().isEmpty()) {
            return new LinkedHashMap<>();
        }
        try {
            return JSON.readValue(json, Map.class);
        } catch (Exception ignored) {
            return new LinkedHashMap<>();
        }
    }

    private static String text(Object value) {
        return value == null || value.toString().isEmpty() ? null : value.toString();
    }

    private static long longValue(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value == null) {
            return 0;
        }
        try {
            return Long.parseLong(value.toString().trim());
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static String clip(String value) {
        String textValue = value == null ? "" : value;
        return textValue.length() <= 200 ? textValue : textValue.substring(0, 200) + "…";
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(Math.max(0, Math.min(millis, 5000)));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
