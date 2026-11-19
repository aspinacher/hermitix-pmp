package com.bb_docs.hermitix.orbit.defect;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * **假外部工单系统**（纯 JDK HttpServer）：接住 {@code DefectExternal} 推过来的请求，
 * 记下**收到的路径 / 请求头 / 请求体**，并按测试指定的状态码回一个可解析的 JSON。
 *
 * <p>用来验「推出去的载荷到底长什么样」——GitHub / Jira / YouTrack 三家的字段名、
 * 认证头形态（Bearer / Basic）、URL 拼法各不相同，这些错了只在真实推送时才暴露。</p>
 */
final class ExternalIssueServer implements Closeable {

    private final HttpServer server;
    private final Map<String, byte[]> bodies = new ConcurrentHashMap<>();
    private final Map<String, String> authHeaders = new ConcurrentHashMap<>();
    private volatile int status = 201;
    private volatile String body = "{\"number\": 42, \"html_url\": \"https://github.com/o/r/issues/42\", \"state\": \"open\"}";

    ExternalIssueServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    int port() {
        return server.getAddress().getPort();
    }

    String base() {
        return "http://127.0.0.1:" + port();
    }

    /** 让后续请求返回指定状态码（用于覆盖 4xx / 5xx 分支）。 */
    void failWith(int code, String responseBody) {
        this.status = code;
        this.body = responseBody;
    }

    /** 重置记录与状态（每个用例前调）。 */
    void reset() {
        bodies.clear();
        authHeaders.clear();
        status = 201;
        body = "{\"number\": 42, \"html_url\": \"https://github.com/o/r/issues/42\", \"state\": \"open\"}";
    }

    String pathOf(String marker) {
        return bodies.keySet().stream().filter(k -> k.contains(marker)).findFirst().orElse(null);
    }

    /** path 为 null（从未收到匹配请求）时回 null——**不许把 null 传进 ConcurrentHashMap.get**。 */
    String bodyOf(String path) {
        if (path == null) {
            return null;
        }
        byte[] raw = bodies.get(path);
        return raw == null ? null : new String(raw, StandardCharsets.UTF_8);
    }

    String authOf(String path) {
        return path == null ? null : authHeaders.get(path);
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath()
                + (exchange.getRequestURI().getQuery() == null ? "" : "?" + exchange.getRequestURI().getQuery());
        byte[] raw;
        try (InputStream in = exchange.getRequestBody()) {
            raw = in.readAllBytes();
        }
        bodies.put(path, raw);
        authHeaders.put(path, exchange.getRequestHeaders().getFirst("Authorization"));
        byte[] out = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, out.length);
        exchange.getResponseBody().write(out);
        exchange.close();
    }
}
