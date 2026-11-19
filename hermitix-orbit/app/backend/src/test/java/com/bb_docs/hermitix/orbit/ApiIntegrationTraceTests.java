package com.bb_docs.hermitix.orbit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 请求追踪（TID）：每个响应都带一个可检索的追踪 ID——出错时随错误信封回给页面，
 * 页面展示**可复制的 TID**，据此在日志里检索定位根因。
 *
 * @author aspinacher
 * @since 2026-10-16
 */
class ApiIntegrationTraceTests extends ApiIntegrationBase {

    @BeforeAll
    static void startServer() throws Exception {
        boot();
    }

    @AfterAll
    static void stopServer() throws Exception {
        shutdown();
    }

    @Test
    void everyResponseCarriesTraceHeader() throws Exception {
        HttpResponse<String> response = send("GET", "/api/v1/users", null);
        String traceId = response.headers().firstValue("X-Request-Id").orElse(null);
        assertNotNull(traceId, "成功响应也要带 X-Request-Id 头");
        assertFalse(traceId.isBlank());
    }

    @Test
    void errorEnvelopeCarriesMatchingTraceId() throws Exception {
        HttpResponse<String> response = send("GET", "/api/v1/no-such-route", null);
        Map<String, Object> body = json(response);
        assertNotEquals(0, body.get("code"), response.body());
        String header = response.headers().firstValue("X-Request-Id").orElse(null);
        assertEquals(header, body.get("traceId"), "错误信封里的 traceId 应与响应头一致");
    }

    @Test
    void inboundTraceIdIsIgnored() throws Exception {
        // TID 由**后端**权威生成：入站带的 X-Request-Id 一律不采信（否则页面显示的 TID 查不到日志）
        String incoming = "trace-from-caller-4f2a";
        HttpResponse<String> response = http.send(
                HttpRequest.newBuilder(URI.create(base + "/api/v1/no-such-route"))
                        .header("X-Request-Id", incoming)
                        .header("Authorization", "Bearer " + token)
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        String header = response.headers().firstValue("X-Request-Id").orElse(null);
        assertNotEquals(incoming, header, "入站 X-Request-Id 不应被沿用");
        assertTrue(header != null && header.matches(
                        "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"),
                "应回一个后端生成的 UUID：" + header);
        assertEquals(header, json(response).get("traceId"), "错误信封里的 traceId 应与响应头一致");
    }

    @Test
    void successEnvelopeStaysClean() throws Exception {
        // 成功信封不塞 traceId（保持载荷干净）；TID 只在响应头里
        Map<String, Object> body = json(send("GET", "/api/v1/users", null));
        assertEquals(0, body.get("code"), body.toString());
        assertFalse(body.containsKey("traceId"), "成功信封不应带 traceId 字段");
    }

    @Test
    void generatedTraceIdIsUuid() throws Exception {
        HttpResponse<String> response = send("GET", "/api/v1/no-such-route", null);
        String traceId = response.headers().firstValue("X-Request-Id").orElse("");
        assertTrue(traceId.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"),
                "本地生成的 TID 应为标准 UUID：" + traceId);
    }
}
