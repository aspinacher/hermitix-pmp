package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 通知渠道**真实投递**（{@link Notifier}）的用例：同包直调（{@code Notifier} 是包内单例）。
 *
 * <p>用一个**本机 HTTP 桩**（JDK {@code HttpServer}）跑 WEBHOOK 全路径——成功（含 HMAC 签名头与正文形状）/
 * 钉钉加签与 {@code errcode} 业务失败 / 非 2xx 重试 / 连不上；用一个**假 SMTP 服务器**（{@link SmtpTestServer}）
 * 跑 EMAIL 真实发信；再钉住「没配 SMTP 返回 PENDING（空串也算没配）」这条语义。</p>
 *
 * <p>不连外网、不依赖凭证。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class NotifierTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("notification.notifier.configValue")) {
            SqlCatalog.loadText("notification", Files.readString(
                    Path.of("app/modules/notification/sql/notification.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("notifier-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("notify.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from sys_config");
    }

    // ── 类型 / 配置守卫 ────────────────────────────────────────────────

    @Test
    void unsupportedTypeAndMissingUrlAreFailed() {
        assertEquals("FAILED", Notifier.send(ctx(), 0, "SMS", "{}", "hi").status(), "不支持的渠道类型");
        assertTrue(Notifier.send(ctx(), 0, "SMS", "{}", "hi").detail().contains("不支持的渠道类型"));

        // 配置为空 / 非法 JSON / 有配置但没 url → 都是「未配置 url」
        assertEquals("FAILED", Notifier.send(ctx(), 0, "WEBHOOK", null, "hi").status());
        assertEquals("FAILED", Notifier.send(ctx(), 0, "WEBHOOK", "not-json", "hi").status());
        assertTrue(Notifier.send(ctx(), 0, "WEBHOOK", "{\"secret\":\"s\"}", "hi").detail().contains("未配置 url"));
    }

    // ── WEBHOOK：成功（签名头 + 正文形状）──────────────────────────────

    @Test
    void webhookSuccessCarriesHmacHeaderAndBody() throws Exception {
        Capture stub = stub(200, "{\"ok\":true}");
        try {
            Notifier.Result result = Notifier.send(ctx(), 0, "WEBHOOK",
                    "{\"url\":\"" + url(stub) + "\",\"secret\":\"s3cr3t\"}", "构建失败");
            assertEquals("SUCCESS", result.status(), result.detail());
            assertTrue(result.detail().contains("第 1 次"), result.detail());

            assertTrue(stub.headers().getOrDefault("x-hermitix-orbit-signature", "").startsWith("sha256="),
                    "带 secret 应加 HMAC 签名头：" + stub.headers());
            assertTrue(stub.headers().containsKey("x-hermitix-orbit-timestamp"), "应带时间戳头");
            String body = stub.body().get();
            assertTrue(body.contains("\"message\":\"构建失败\""), body);
            assertTrue(body.contains("\"source\":\"hermitix-orbit\""), body);
        } finally {
            stub.server().stop(0);
        }
    }

    // ── WEBHOOK：钉钉加签 + errcode 业务失败 ───────────────────────────

    @Test
    void dingtalkSignsUrlAndTreatsNonZeroErrcodeAsFailure() throws Exception {
        Capture bad = stub(200, "{\"errcode\":310000,\"errmsg\":\"sign not match\"}");
        Capture good = stub(200, "{\"errcode\":0,\"errmsg\":\"ok\"}");
        try {
            Notifier.Result failed = Notifier.send(ctx(), 0, "WEBHOOK",
                    "{\"url\":\"" + url(bad) + "\",\"sign\":\"DINGTALK\",\"secret\":\"s\"}", "告警");
            assertEquals("FAILED", failed.status());
            assertTrue(failed.detail().contains("钉钉 errcode=310000"), failed.detail());
            assertTrue(bad.path().get().contains("timestamp="), "加签后 URL 应带 timestamp：" + bad.path().get());
            assertTrue(bad.path().get().contains("sign="), "加签后 URL 应带 sign：" + bad.path().get());
            assertTrue(bad.body().get().contains("\"msgtype\":\"text\""), bad.body().get());

            Notifier.Result ok = Notifier.send(ctx(), 0, "WEBHOOK",
                    "{\"url\":\"" + url(good) + "\",\"sign\":\"DINGTALK\",\"secret\":\"s\"}", "告警");
            assertEquals("SUCCESS", ok.status(), ok.detail());
        } finally {
            bad.server().stop(0);
            good.server().stop(0);
        }
    }

    // ── WEBHOOK：重试 / 连不上 ─────────────────────────────────────────

    @Test
    void non2xxIsRetriedThreeTimes() throws Exception {
        Capture stub = stub(500, "boom");
        try {
            Notifier.Result result = Notifier.send(ctx(), 0, "WEBHOOK", "{\"url\":\"" + url(stub) + "\"}", "hi");
            assertEquals("FAILED", result.status());
            assertTrue(result.detail().contains("HTTP 500"), result.detail());
            assertTrue(result.detail().contains("已尝试 3 次"), "非 2xx 应重试到上限：" + result.detail());
        } finally {
            stub.server().stop(0);
        }
    }

    @Test
    void unreachableHostFailsWithReadableReason() {
        Notifier.Result result = Notifier.send(ctx(), 0, "WEBHOOK", "{\"url\":\"http://127.0.0.1:1/h\"}", "hi");
        assertEquals("FAILED", result.status());
        assertTrue(result.detail().contains("已尝试 3 次"), result.detail());
    }

    // ── 限流 ────────────────────────────────────────────────────────────

    @Test
    void throttleWaitsBetweenSendsOnSameChannel() throws Exception {
        Capture stub = stub(200, "{}");
        try {
            String config = "{\"url\":\"" + url(stub) + "\",\"minIntervalMs\":300}";
            long channel = 5001L;
            long start = System.nanoTime();
            Notifier.send(ctx(), channel, "WEBHOOK", config, "一");
            Notifier.send(ctx(), channel, "WEBHOOK", config, "二");
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;
            assertTrue(elapsedMs >= 150, "同渠道两次投递应被限流拉开到 ~300ms，实测 " + elapsedMs + "ms");
        } finally {
            stub.server().stop(0);
        }
    }

    // ── WEBHOOK：无签名 secret + 限流参数的字符串形态（TD-1 第十五批）───

    @Test
    void webhookWithoutSecretSendsUnsigned() throws Exception {
        Capture stub = stub(200, "{\"ok\":true}");
        try {
            // 既无 secret 也无 sign ⇒ 走「无签名」直发（dingtalkSignedUrl 的 secret==null 短路）
            Notifier.Result result = Notifier.send(ctx(), 0, "WEBHOOK", "{\"url\":\"" + url(stub) + "\"}", "hi");
            assertEquals("SUCCESS", result.status(), result.detail());
            assertFalse(stub.headers().containsKey("x-hermitix-orbit-signature"), "无 secret 不应带签名头：" + stub.headers());
        } finally {
            stub.server().stop(0);
        }
    }

    @Test
    void minIntervalMsAcceptsStringAndFallsBackOnGarbage() throws Exception {
        Capture stub = stub(200, "{}");
        try {
            // 字符串数字：longValue 走 parse 分支（此前只有 JSON 数字形态被测过）
            String config = "{\"url\":\"" + url(stub) + "\",\"minIntervalMs\":\"200\"}";
            long start = System.nanoTime();
            Notifier.send(ctx(), 7001L, "WEBHOOK", config, "一");
            Notifier.send(ctx(), 7001L, "WEBHOOK", config, "二");
            long elapsedMs = (System.nanoTime() - start) / 1_000_000;
            assertTrue(elapsedMs >= 100, "字符串限流参数应生效拉开 ~200ms，实测 " + elapsedMs + "ms");
            // 非数字 ⇒ 回落 0（不等待、不抛）
            String garbage = "{\"url\":\"" + url(stub) + "\",\"minIntervalMs\":\"abc\"}";
            long start2 = System.nanoTime();
            Notifier.send(ctx(), 7002L, "WEBHOOK", garbage, "三");
            Notifier.send(ctx(), 7002L, "WEBHOOK", garbage, "四");
            long elapsed2 = (System.nanoTime() - start2) / 1_000_000;
            assertTrue(elapsed2 < 200, "非法限流参数按 0 处理（不等待），实测 " + elapsed2 + "ms");
        } finally {
            stub.server().stop(0);
        }
    }

    @Test
    void interruptedDeliveryReportsFailedAndRecovers() throws Exception {
        Capture stub = stub(200, "{}");
        try {
            // 第一发：字符串限流 3000ms + 记录 LAST_SENT
            String config = "{\"url\":\"" + url(stub) + "\",\"minIntervalMs\":\"3000\"}";
            assertEquals("SUCCESS", Notifier.send(ctx(), 8001L, "WEBHOOK", config, "首发").status());
            // 预置中断标记 ⇒ 第二发的限流 sleep 先吃中断（sleep 内部再置位），
            // 随后 CLIENT.send 也因中断立即抛 ⇒ "投递被中断"（两条中断分支一次打通）
            Thread.currentThread().interrupt();
            try {
                Notifier.Result result = Notifier.send(ctx(), 8001L, "WEBHOOK", config, "二发");
                assertEquals("FAILED", result.status(), "中断的投递应记 FAILED：" + result.detail());
                assertTrue(result.detail().contains("投递被中断"), result.detail());
            } finally {
                Thread.interrupted(); // 清中断标记，不污染后续用例
            }
            // 标记清掉后照常投递（线程状态未被破坏）
            Thread.sleep(3100); // 等限流窗口过去，避免上一发的 LAST_SENT 卡住本发
            assertEquals("SUCCESS", Notifier.send(ctx(), 8001L, "WEBHOOK", config, "恢复发").status());
        } finally {
            stub.server().stop(0);
        }
    }

    // ── EMAIL：PENDING 语义 ────────────────────────────────────────────

    @Test
    void emailWithoutHostOrWithBlankHostIsPending() {
        Notifier.Result absent = Notifier.send(ctx(), 0, "EMAIL", "{\"to\":[\"a@x.com\"]}", "hi");
        assertEquals("PENDING", absent.status(), "没配 SMTP 是 PENDING、不是 FAILED");
        assertTrue(absent.detail().contains("未配置 SMTP"));

        // 设置页清空存成空串——blank 也必须算「没配」
        Notifier.Result blank = Notifier.send(ctx(), 0, "EMAIL", "{\"host\":\"   \",\"to\":[\"a@x.com\"]}", "hi");
        assertEquals("PENDING", blank.status(), "host 为空白串也要按 PENDING");
    }

    // ── EMAIL：真实发信（含收件人两种写法与平台配置回落）───────────────

    @Test
    void emailDeliversOverFakeSmtpWithListRecipients() throws Exception {
        AtomicReference<String> captured = new AtomicReference<>();
        try (ServerSocket smtp = SmtpTestServer.start(captured)) {
            String config = "{\"host\":\"127.0.0.1\",\"port\":\"" + smtp.getLocalPort() + "\","
                    + "\"to\":[\"a@x.com\",\"b@y.com\"],\"subject\":\"构建失败\",\"from\":\"from@hermitix-orbit\"}";
            Notifier.Result result = Notifier.send(ctx(), 0, "EMAIL", config, "第一行");
            assertEquals("SUCCESS", result.status(), result.detail());

            String message = captured.get();
            assertTrue(message.contains("To: a@x.com, b@y.com"), message);
            assertTrue(message.contains("Subject: 构建失败"), message);
            assertTrue(message.contains("第一行"), "报文应含正文");
        }
    }

    @Test
    void emailFallsBackToPlatformConfigAndAcceptsCommaRecipients() throws Exception {
        AtomicReference<String> captured = new AtomicReference<>();
        try (ServerSocket smtp = SmtpTestServer.start(captured)) {
            // host/port 不在渠道配置里 → 回落到 sys_config 的 notify.smtp.*
            db.execute("insert into sys_config (config_key, config_value) values ('notify.smtp.host', '127.0.0.1')");
            db.execute("insert into sys_config (config_key, config_value) values ('notify.smtp.port', ?)",
                    List.of(String.valueOf(smtp.getLocalPort())));

            Notifier.Result result = Notifier.send(ctx(), 0, "EMAIL", "{\"to\":\"a@x.com, b@y.com\"}", "hi");
            assertEquals("SUCCESS", result.status(), result.detail());
            assertTrue(captured.get().contains("To: a@x.com, b@y.com"), captured.get());
        }
    }

    @Test
    void emailWithoutRecipientsFails() throws Exception {
        AtomicReference<String> captured = new AtomicReference<>();
        try (ServerSocket smtp = SmtpTestServer.start(captured)) {
            String config = "{\"host\":\"127.0.0.1\",\"port\":\"" + smtp.getLocalPort() + "\",\"to\":[]}";
            Notifier.Result result = Notifier.send(ctx(), 0, "EMAIL", config, "hi");
            assertEquals("FAILED", result.status());
            assertTrue(result.detail().contains("没有收件人"), result.detail());
        }
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static ScriptContext ctx() {
        return new ScriptContext(db);
    }

    private record Capture(HttpServer server, AtomicReference<String> body,
                           AtomicReference<String> path, Map<String, String> headers) {
    }

    private static String url(Capture capture) {
        return "http://127.0.0.1:" + capture.server().getAddress().getPort() + "/h";
    }

    /** 起一个本机 HTTP 桩：固定状态码 + 应答体，顺手把请求 URI / 头 / 正文记下来。 */
    private static Capture stub(int status, String response) throws IOException {
        AtomicReference<String> body = new AtomicReference<>("");
        AtomicReference<String> path = new AtomicReference<>("");
        Map<String, String> headers = new ConcurrentHashMap<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            path.set(exchange.getRequestURI().toString());
            exchange.getRequestHeaders().forEach((name, values) -> {
                if (!values.isEmpty()) {
                    headers.put(name.toLowerCase(), String.join(",", values));
                }
            });
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return new Capture(server, body, path, headers);
    }
}
