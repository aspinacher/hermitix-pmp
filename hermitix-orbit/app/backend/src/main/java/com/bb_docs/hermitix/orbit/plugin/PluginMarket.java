package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **插件市场 / 远程仓库**（H-17）：从一个**远程仓库**（系统配置 `plugin.market.url`）拉索引，列出可安装插件
 * （标注本机是否已装 / 已装版本），并支持**一键安装**（下载 → 校验 sha256 → 走既有的 {@link PluginInstaller} 安装链）。
 *
 * <p>索引约定：`&lt;base&gt;/index.json` →
 * `{"plugins":[{id,name,version,description,vendor,download,sha256?,signature?}]}`；`download` 相对 `base`
 * （也允许绝对 URL）。`sha256`（可选）不符即拒绝；`signature`（可选）交给既有的**签名校验链**。</p>
 *
 * <p>仓库地址来自系统配置，**空 = 未启用**（列表返回空、安装报错）。写入配置限管理员（内核锚定 `ADMIN`）。</p>
 */
public class PluginMarket {

    private static final Logger log = LoggerFactory.getLogger(PluginMarket.class);
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private static final ObjectMapper JSON = new ObjectMapper();

    private final PluginInstaller installer;
    private final PluginRegistry registry;
    private final SystemConfigStore configStore;

    public PluginMarket(PluginInstaller installer, PluginRegistry registry, SystemConfigStore configStore) {
        this.installer = installer;
        this.registry = registry;
        this.configStore = configStore;
    }

    /** 市场地址（去尾斜杠）；未配置返回 null。 */
    private String baseUrl() {
        String url = configStore.get("plugin.market.url");
        if (url == null || url.trim().isEmpty()) {
            return null;
        }
        return url.trim().replaceAll("/+$", "");
    }

    /** 市场里的插件（带本机安装状态）：`[{…索引字段, installed, installedVersion}]`；未配置市场返回空表。 */
    public List<Map<String, Object>> list() {
        String base = baseUrl();
        if (base == null) {
            return List.of();
        }
        Map<String, String> installed = new LinkedHashMap<>();
        for (Map<String, Object> row : registry.list()) {
            installed.put(String.valueOf(row.get("id")), str(row.get("version")));
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> entry : index(base)) {
            Map<String, Object> item = new LinkedHashMap<>(entry);
            String id = str(entry.get("id"));
            item.put("installed", installed.containsKey(id));
            item.put("installedVersion", installed.get(id));
            result.add(item);
        }
        return result;
    }

    /** 一键安装：下载 → 校验 sha256（若有）→ 走既有安装链（含签名校验）。 */
    public Map<String, Object> install(String id) {
        String base = baseUrl();
        if (base == null) {
            throw ApiException.invalid("未配置插件市场地址（系统设置 › 插件市场）");
        }
        String target = id == null ? "" : id.trim();
        if (target.isEmpty()) {
            throw ApiException.invalid("请给出插件 id");
        }
        Map<String, Object> entry = null;
        for (Map<String, Object> candidate : index(base)) {
            if (target.equals(str(candidate.get("id")))) {
                entry = candidate;
                break;
            }
        }
        if (entry == null) {
            throw ApiException.invalid("市场里没有插件：" + target);
        }
        String download = str(entry.get("download"));
        if (download == null || download.isEmpty()) {
            throw ApiException.invalid("市场条目缺少 download：" + target);
        }
        byte[] bytes = get(resolve(base, download));
        String sha = str(entry.get("sha256"));
        if (sha != null && !sha.isBlank() && !sha.equalsIgnoreCase(sha256(bytes))) {
            throw ApiException.invalid("下载校验失败（sha256 不符）：" + target);
        }
        log.info("插件市场安装：{}（{} 字节，来自 {}）", target, bytes.length, base);
        return installer.install(bytes, str(entry.get("signature")), download);
    }

    /** 拉取并解析索引。 */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> index(String base) {
        String text = new String(get(resolve(base, "index.json")), StandardCharsets.UTF_8);
        try {
            Map<String, Object> parsed = JSON.readValue(text, Map.class);
            Object plugins = parsed.get("plugins");
            if (!(plugins instanceof List)) {
                return List.of();
            }
            List<Map<String, Object>> result = new ArrayList<>();
            for (Object item : (List<Object>) plugins) {
                if (item instanceof Map) {
                    result.add((Map<String, Object>) item);
                }
            }
            return result;
        } catch (RuntimeException error) {
            throw ApiException.invalid("解析市场索引失败：" + error.getMessage());
        }
    }

    private static String resolve(String base, String path) {
        return path.startsWith("http://") || path.startsWith("https://")
                ? path
                : base + "/" + path.replaceAll("^/+", "");
    }

    private byte[] get(String url) {
        try {
            HttpResponse<byte[]> response = HTTP.send(
                    HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).GET().build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() / 100 != 2) {
                throw ApiException.invalid("市场请求失败（HTTP " + response.statusCode() + "）：" + url);
            }
            return response.body();
        } catch (ApiException error) {
            throw error;
        } catch (Exception error) {
            throw ApiException.invalid("市场请求出错：" + url + "（" + error.getMessage() + "）");
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception error) {
            throw ApiException.invalid("计算 sha256 失败：" + error.getMessage());
        }
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }
}
