package com.bb_docs.hermitix.mock.server.tools;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 出站 HTTP 调用（脚本 {@code request.tools.http}）：GET / POST / POST-JSON / PUT / DELETE。
 *
 * <p><b>为什么用 JDK 的 {@code java.net.http.HttpClient}</b>：它是 JDK 11+ 的标准
 * HTTP 客户端（连接复用、超时、HTTP/2），**零新增依赖**——挡板只要"发个请求拿响应"，
 * 不必为引 HttpClient5 付 2.6MB。与 {@link Codecs} 用 JDK 标准库同一判断。
 *
 * <p>典型用途：JOB 脚本定时调外部系统、交易脚本串联下游。
 * 缺省超时 10s（可逐个调用覆盖）；**不吞异常**——网络失败抛出，脚本可 try/catch。
 */
public final class HttpOut {

    private final HttpClient client;

    public HttpOut() {
        this.client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    }

    /** GET。 */
    public HttpResult get(String url) {
        return get(url, null, 10_000);
    }

    public HttpResult get(String url, Map<String, String> headers, int timeoutMs) {
        return send("GET", url, null, "application/json", headers, timeoutMs);
    }

    /** POST 原始文本体。 */
    public HttpResult post(String url, String body, String contentType) {
        return send("POST", url, body, contentType, null, 10_000);
    }

    /** POST JSON（Content-Type: application/json）。 */
    public HttpResult postJson(String url, String json) {
        return send("POST", url, json, "application/json", null, 10_000);
    }

    public HttpResult postJson(String url, String json, Map<String, String> headers, int timeoutMs) {
        return send("POST", url, json, "application/json", headers, timeoutMs);
    }

    /** POST 表单（{@code application/x-www-form-urlencoded}）。 */
    public HttpResult postForm(String url, Map<String, String> form) {
        StringBuilder sb = new StringBuilder();
        if (form != null) {
            for (Map.Entry<String, String> e : form.entrySet()) {
                if (sb.length() > 0) {
                    sb.append('&');
                }
                sb.append(new Codecs().urlEncode(e.getKey())).append('=')
                    .append(new Codecs().urlEncode(e.getValue()));
            }
        }
        return send("POST", url, sb.toString(), "application/x-www-form-urlencoded", null, 10_000);
    }

    /** PUT 原文体。 */
    public HttpResult put(String url, String body, String contentType) {
        return send("PUT", url, body, contentType, null, 10_000);
    }

    /** DELETE。 */
    public HttpResult delete(String url) {
        return send("DELETE", url, null, null, null, 10_000);
    }

    /** 通用发送。 */
    public HttpResult send(String method, String url, String body, String contentType,
                           Map<String, String> headers, int timeoutMs) {
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofMillis(timeoutMs > 0 ? timeoutMs : 10_000));
            if (contentType != null && body != null) {
                b.header("Content-Type", contentType);
            }
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    b.header(e.getKey(), e.getValue());
                }
            }
            HttpRequest.BodyPublisher pub = body == null
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8);
            b.method(method, pub);
            HttpResponse<String> resp = client.send(b.build(), HttpResponse.BodyHandlers.ofString(
                StandardCharsets.UTF_8));
            Map<String, String> hs = new LinkedHashMap<>();
            resp.headers().map().forEach((k, v) -> {
                if (v != null && !v.isEmpty()) {
                    hs.put(k.toLowerCase(java.util.Locale.ROOT), v.get(0));
                }
            });
            return new HttpResult(resp.statusCode(), resp.body(), hs);
        } catch (Exception e) {
            throw new IllegalStateException("出站 HTTP 调用失败 " + method + " " + url + ": " + e.getMessage(), e);
        }
    }
}
