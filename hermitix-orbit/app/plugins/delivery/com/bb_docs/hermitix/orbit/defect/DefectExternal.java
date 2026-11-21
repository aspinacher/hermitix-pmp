package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 缺陷 ↔ 外部工单（`GET` / `POST .../defects/{id}/external`，需 `defect:manage`）。
 *
 * <p>`POST` 把缺陷**推送到外部**并回链，按配置的 `system` **分派连接器**——当前支持 **GitHub Issues**
 * （`POST &lt;apiBase&gt;/repos/&lt;repo&gt;/issues`，`Bearer token`）、**Jira**（`POST &lt;apiBase&gt;/rest/api/2/issue`，
 * Basic 认证，`repo` 当**项目 key**、`token` 填 `邮箱:API令牌`）与 **YouTrack**（`POST &lt;apiBase&gt;/api/issues`，
 * `Bearer` 永久令牌，`repo` 当项目 shortName）。成功后记下工单号 / 链接 / 状态
 * （`defect_external`，按缺陷 1:1，重复推送则更新）；`GET` 返回已建链接（没有则空对象）。</p>
 *
 * <p>未启用 / 配置不全 / 外部非 2xx 都回 **1001** 并带原因，不 500。</p>
 */
public class DefectExternal implements ApiHandler {

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public Object handle(ScriptContext ctx) {
        long defectId = ctx.pathId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        if ("GET".equals(method)) {
            Map<String, Object> link = ctx.db.one(ctx.sql("defect.external.link"), Arrays.asList(defectId));
            return ctx.ok(link == null ? new LinkedHashMap<>() : link);
        }

        Map<String, Object> config = ctx.db.one(ctx.sql("defect.externalConfig.get"));
        if (config == null || !DefectExternalConfig.toBool(config.get("enabled"))) {
            return ctx.error(1001, "未启用外部缺陷同步（先在「外部系统」里配置）");
        }
        String repo = DefectExternalConfig.text(config.get("repo"));
        String token = DefectExternalConfig.text(config.get("token"));
        if (repo == null || token == null) {
            return ctx.error(1001, "外部系统未配置齐全（目标 / 令牌）");
        }
        String system = DefectExternalConfig.text(config.get("system"));
        system = system == null ? "GITHUB" : system.toUpperCase(java.util.Locale.ROOT);
        String apiBase = DefectExternalConfig.text(config.get("apiBase"));
        if (apiBase == null) {
            apiBase = "GITHUB".equals(system) ? "https://api.github.com" : "";
        }
        if (apiBase.isEmpty()) {
            return ctx.error(1001, "Jira / YouTrack 需填 API 基址（如 https://your.atlassian.net）");
        }

        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        Map<String, Object> defect = ctx.db.one(
                ctx.sql("defect.detail.select") + " " + ctx.sql("defect.detail.whereType"),
                Arrays.asList(defectId, projectId, workType));
        if (defect == null) {
            return ctx.error(1004, "缺陷不存在");
        }

        String summary = "#" + defectId + " " + (defect.get("title") == null ? "" : defect.get("title"));
        String description = defect.get("description") == null ? "" : defect.get("description").toString();
        Map<String, Object> issue;
        if ("JIRA".equals(system)) {
            issue = createJiraIssue(apiBase, repo, token, summary, description);
        } else if ("YOUTRACK".equals(system)) {
            issue = createYouTrackIssue(apiBase, repo, token, summary, description);
        } else {
            issue = createGithubIssue(apiBase, repo, token, summary, "由 Hermitix 同步的缺陷：\n\n" + description);
        }
        String key = str(issue.get("key"));
        String url = str(issue.get("url"));
        String state = str(issue.get("state"));

        String now = ctx.now();
        if (ctx.db.one(ctx.sql("defect.external.link"), Arrays.asList(defectId)) == null) {
            ctx.db.insert(ctx.sql("defect.external.insert"),
                    Arrays.asList(defectId, system, key, url, state, now));
        } else {
            ctx.db.execute(ctx.sql("defect.external.update"),
                    Arrays.asList(system, key, url, state, now, defectId));
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("system", system);
        result.put("externalKey", key);
        result.put("externalUrl", url);
        result.put("state", state);
        return ctx.ok(result);
    }

    /** GitHub Issues：`POST <apiBase>/repos/<repo>/issues`（Bearer token）→ 归一成 `{key, url, state}`。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> createGithubIssue(String apiBase, String repo, String token,
                                                         String title, String body) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", title);
        payload.put("body", body);
        Map<String, Object> issue = post(apiBase + "/repos/" + repo + "/issues",
                request -> request.header("Authorization", "Bearer " + token)
                        .header("Accept", "application/vnd.github+json"), payload);
        Map<String, Object> normalized = new LinkedHashMap<>();
        normalized.put("key", issue.get("number") == null ? null : String.valueOf(issue.get("number")));
        normalized.put("url", issue.get("html_url"));
        normalized.put("state", issue.get("state"));
        return normalized;
    }

    /** Jira：`POST <apiBase>/rest/api/2/issue`（Basic 认证，`token` 为 `邮箱:API令牌`；`repo` 是项目 key）。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> createJiraIssue(String apiBase, String projectKey, String token,
                                                       String summary, String description) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("summary", summary);
        fields.put("description", description);
        fields.put("issuetype", Map.of("name", "Bug"));
        fields.put("project", Map.of("key", projectKey));
        Map<String, Object> payload = Map.of("fields", fields);
        String basic = Base64.getEncoder().encodeToString(token.getBytes(StandardCharsets.UTF_8));
        Map<String, Object> issue = post(apiBase + "/rest/api/2/issue",
                request -> request.header("Authorization", "Basic " + basic), payload);
        String key = issue.get("key") == null ? null : issue.get("key").toString();
        Map<String, Object> normalized = new LinkedHashMap<>();
        normalized.put("key", key);
        normalized.put("url", key == null ? null : apiBase + "/browse/" + key);
        normalized.put("state", "open");
        return normalized;
    }

    /** YouTrack：`POST <apiBase>/api/issues?fields=idReadable,id`（Bearer 永久令牌；`repo` 是项目 shortName / id）。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> createYouTrackIssue(String apiBase, String project, String token,
                                                           String summary, String description) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("project", Map.of("id", project));
        payload.put("summary", summary);
        payload.put("description", description);
        Map<String, Object> issue = post(apiBase + "/api/issues?fields=idReadable,id",
                request -> request.header("Authorization", "Bearer " + token), payload);
        String key = issue.get("idReadable") == null ? null : issue.get("idReadable").toString();
        Map<String, Object> normalized = new LinkedHashMap<>();
        normalized.put("key", key);
        normalized.put("url", key == null ? null : apiBase + "/issue/" + key);
        normalized.put("state", "open");
        return normalized;
    }

    /** POST 一个 JSON，返回响应体解析后的对象；非 2xx / 网络错都回 1001 并说清原因。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> post(String url, java.util.function.Consumer<HttpRequest.Builder> headers,
                                            Map<String, Object> payload) {
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "application/json");
            headers.accept(request);
            HttpResponse<String> response = HTTP.send(
                    request.POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(payload), StandardCharsets.UTF_8)).build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() / 100 != 2) {
                throw ApiException.invalid("外部系统返回 HTTP " + response.statusCode() + "：" + truncate(response.body()));
            }
            return JSON.readValue(response.body(), Map.class);
        } catch (ApiException error) {
            throw error;
        } catch (Exception error) {
            throw ApiException.invalid("推送外部工单失败：" + error.getMessage());
        }
    }

    private static String str(Object value) {
        return value == null ? null : value.toString();
    }

    private static String truncate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() > 200 ? text.substring(0, 200) : text;
    }
}
