package com.bb_docs.hermitix.orbit.board;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 看板 Webhook 真实投递：成功（含 HMAC 签名头）/ 非 2xx / 连不上——三种结局的可读说明。
 * 同包直调（{@link WebhookSender} 是包内单例，仅由 {@link TodoWebhookHandler} 触发）。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
class WebhookSenderTests {

    @Test
    void successNon2xxAndUnreachable() throws Exception {
        HttpServer ok = stub(200, "{\"ok\":true}");
        HttpServer bad = stub(500, "boom");
        try {
            String okUrl = "http://127.0.0.1:" + ok.getAddress().getPort() + "/h";
            String badUrl = "http://127.0.0.1:" + bad.getAddress().getPort() + "/h";

            assertTrue(WebhookSender.post(okUrl, "SECRET", "{\"a\":1}").startsWith("SUCCESS HTTP 200"));
            assertTrue(WebhookSender.post(badUrl, null, "{}").startsWith("FAILED HTTP 500"));
            // 端口 1 连不上 → 异常分支
            assertTrue(WebhookSender.post("http://127.0.0.1:1/h", null, "{}").startsWith("FAILED"));
        } finally {
            ok.stop(0);
            bad.stop(0);
        }
    }

    private static HttpServer stub(int status, String body) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/", exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return server;
    }
}
