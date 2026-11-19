package com.bb_docs.hermitix.orbit;

import com.bb_docs.hermitix.orbit.notification.SmtpTestServer;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 通知渠道**真实投递**：邮件走假 SMTP、Webhook 走进程内 HTTP 桩——覆盖 Notifier 的邮件分支、
 * 收件人逗号串解析、以及 `minIntervalMs` 限流等待。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
class ApiIntegrationNotifyTests extends ApiIntegrationBase {

    @BeforeAll
    static void startServer() throws Exception {
        boot();
    }

    @AfterAll
    static void stopServer() throws Exception {
        shutdown();
    }

    @Test
    void emailDeliveryOverSmtpStub() throws Exception {
        AtomicReference<String> captured = new AtomicReference<>();
        try (ServerSocket smtp = SmtpTestServer.start(captured)) {
            long channel = create("POST", "/api/v1/notification-channels", map(
                    "name", "集成邮件成功", "type", "EMAIL", "enabled", true,
                    "config", map("host", "127.0.0.1", "port", String.valueOf(smtp.getLocalPort()),
                            "to", List.of("qa@x.com"), "subject", "集成邮件", "from", "noreply@hermitix-orbit")));
            Map<String, Object> result = data(send("POST", "/api/v1/notification-channels/" + channel + "/test", map()));
            assertEquals("SUCCESS", result.get("status"), String.valueOf(result));
            assertOk("DELETE", "/api/v1/notification-channels/" + channel, null);
        }
    }

    @Test
    void emailCommaSeparatedRecipients() throws Exception {
        // `to` 是逗号串（非数组）→ 命中 recipients 的字符串分支
        AtomicReference<String> captured = new AtomicReference<>();
        try (ServerSocket smtp = SmtpTestServer.start(captured)) {
            long channel = create("POST", "/api/v1/notification-channels", map(
                    "name", "逗号收件", "type", "EMAIL", "enabled", true,
                    "config", map("host", "127.0.0.1", "port", String.valueOf(smtp.getLocalPort()),
                            "to", "a@x.com, b@x.com", "from", "noreply@hermitix-orbit")));
            Map<String, Object> result = data(send("POST", "/api/v1/notification-channels/" + channel + "/test", map()));
            assertEquals("SUCCESS", result.get("status"), String.valueOf(result));
            assertOk("DELETE", "/api/v1/notification-channels/" + channel, null);
        }
    }

    @Test
    void webhookThrottleBranch() throws Exception {
        // minIntervalMs > 0：同渠道连续两次投递，第二次触发限流等待
        HttpServer stub = HttpServer.create(new InetSocketAddress(0), 0);
        stub.createContext("/", exchange -> {
            byte[] body = "{\"errcode\":0}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        stub.start();
        try {
            String url = "http://127.0.0.1:" + stub.getAddress().getPort() + "/hook";
            long channel = create("POST", "/api/v1/notification-channels", map(
                    "name", "限流渠道", "type", "WEBHOOK", "enabled", true,
                    "config", map("url", url, "sign", "NONE", "minIntervalMs", 50)));
            assertOk("POST", "/api/v1/notification-channels/" + channel + "/test", map());
            assertOk("POST", "/api/v1/notification-channels/" + channel + "/test", map());
            assertOk("DELETE", "/api/v1/notification-channels/" + channel, null);
        } finally {
            stub.stop(0);
        }
    }
}
