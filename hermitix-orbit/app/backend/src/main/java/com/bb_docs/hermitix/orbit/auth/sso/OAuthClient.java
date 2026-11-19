package com.bb_docs.hermitix.orbit.auth.sso;

import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * OAuth2 的**令牌交换与用户信息拉取**（授权码流的后两步）：`java.net.http`，不引新依赖。
 *
 * <p>换 token 走 **form-encoded** POST（`grant_type=authorization_code`）；取用户信息走 Bearer GET。
 * 请求都带 `Accept: application/json`（GitHub 默认返回 form-encoded，靠它要回 JSON）。</p>
 */
final class OAuthClient {

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private static final Duration TIMEOUT = Duration.ofSeconds(8);
    private static final ObjectMapper JSON = new ObjectMapper();

    private OAuthClient() {
    }

    /** 用授权码换 access_token；失败返回 null。 */
    static String exchangeCode(String tokenUrl, String clientId, String clientSecret,
                               String code, String redirectUri) {
        StringBuilder form = new StringBuilder();
        form.append("grant_type=authorization_code");
        form.append("&code=").append(enc(code));
        form.append("&client_id=").append(enc(clientId == null ? "" : clientId));
        form.append("&client_secret=").append(enc(clientSecret == null ? "" : clientSecret));
        form.append("&redirect_uri=").append(enc(redirectUri == null ? "" : redirectUri));
        Map<String, Object> body = post(tokenUrl, form.toString());
        if (body == null) {
            return null;
        }
        Object token = body.get("access_token");
        // 少数实现把 token 放在 data 里（如飞书 v2）
        if (token == null && body.get("data") instanceof Map<?, ?> data) {
            token = data.get("access_token");
        }
        return token == null ? null : token.toString();
    }

    /** 取用户信息（Bearer GET）；失败返回 null。 */
    static Map<String, Object> userinfo(String url, String accessToken) {
        if (url == null || url.isEmpty()) {
            return null;
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(TIMEOUT)
                    .header("Accept", "application/json")
                    .header("Authorization", "Bearer " + accessToken)
                    .GET()
                    .build();
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return null;
            }
            Map<String, Object> parsed = parse(response.body());
            // 常见包装：{ "data": {...} }
            if (parsed.get("data") instanceof Map<?, ?> data && !parsed.containsKey("sub")) {
                Map<String, Object> merged = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : data.entrySet()) {
                    merged.put(String.valueOf(entry.getKey()), entry.getValue());
                }
                // 顶层字段也并入（避免漏掉 sub/openid）
                parsed.forEach(merged::putIfAbsent);
                return merged;
            }
            return parsed;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Map<String, Object> post(String url, String form) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(TIMEOUT)
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return null;
            }
            return parse(response.body());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception ignored) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> parse(String body) {
        if (body == null || body.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            return JSON.readValue(body, Map.class);
        } catch (Exception ignored) {
            // 非 JSON（如 form-encoded）尝试解析
            Map<String, Object> map = new LinkedHashMap<>();
            for (String pair : body.split("&")) {
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    map.put(pair.substring(0, eq), java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
                }
            }
            return map;
        }
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
