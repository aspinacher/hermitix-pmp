package com.bb_docs.hermitix.orbit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 请求入口的**边界分支**：畸形 JSON 体、非法 UTF-8 体、坏 / 非 Bearer 令牌、非接口路径的非法方法。
 * 这些都在业务处理器之前发生，且失败也要回**统一 JSON 信封**（不能吐 Jetty 的 HTML 错误页）。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
class ApiIntegrationRequestTests extends ApiIntegrationBase {

    @BeforeAll
    static void startServer() throws Exception {
        boot();
    }

    @AfterAll
    static void stopServer() throws Exception {
        shutdown();
    }

    @Test
    void malformedBodyAndAuthEdges() throws Exception {
        // 体是非法 JSON → 按空体处理 → 业务校验失败（非 0 码，不 500）
        HttpResponse<String> badJson = sendJson("POST", "/api/v1/auth/login", "{不是合法 JSON");
        assertEquals(200, badJson.statusCode());
        assertTrue(!Integer.valueOf(0).equals(json(badJson).get("code")), badJson.body());

        // 非法 UTF-8 体 → 解码即失败（1001），且仍是 JSON 信封
        HttpResponse<String> badUtf8 = sendBytes("POST", "/api/v1/auth/login", "application/json",
                new byte[]{(byte) 0xC3, (byte) 0x28, (byte) 0xA0});
        assertTrue(badUtf8.body().startsWith("{"), "应回 JSON 信封：" + badUtf8.body());
        assertEquals(1001, json(badUtf8).get("code"));

        // 非 Bearer 头 / 坏令牌 → 视为未登录 → 受保护接口 401
        assertEquals(401, sendWithAuth("GET", "/api/v1/users", "Token abc").statusCode());
        assertEquals(401, sendWithAuth("GET", "/api/v1/users", "Bearer not-a-jwt").statusCode());

        // 非接口路径的非法方法 → 405（静态资源只接 GET / HEAD）
        HttpResponse<String> wrongMethod = sendAnon("POST", "/some/page");
        assertEquals(405, wrongMethod.statusCode());
        assertTrue(wrongMethod.body().contains("code"));
    }
}
