package com.bb_docs.hermitix.orbit.board;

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

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 看板事件 → 项目 Webhook 投递（{@link TodoWebhookHandler}）的**处理器层**用例：真 SQLite + 真 SQL 目录
 * + 真 HTTP 桩（JDK {@code HttpServer}，同 {@code WebhookSenderTests} 的路子）。
 *
 * <p>钉住订阅匹配的边界：**别的事件不投**、**载荷缺字段不投**、`events` 不含该事件不投、空 URL 不投
 * （都不落记录）；匹配上就真 POST 并按结果落一条 `pm_webhook_record`（SUCCESS / FAILED）。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class TodoWebhookHandlerTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "todo";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("project-board.webhookRecord.insert")) {
            SqlCatalog.loadText("project-board", Files.readString(
                    Path.of("app/plugins/project-board/sql/project-board.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("todo-webhook-handler-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("wh.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/project-board/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from pm_webhook_record");
        db.execute("delete from pm_webhook");
    }

    @Test
    void ignoresOtherEventsAndIncompletePayloads() {
        hook("", "http://127.0.0.1:1/never-hit", 1);

        fire("some.other.event", payload("todo.created"));
        assertEquals(0, records(), "不是 board.todo.changed → 直接返回");

        fire("board.todo.changed", Map.of("projectId", PROJECT));
        assertEquals(0, records(), "载荷缺 workType/event → 直接返回");

        fire("board.todo.changed", Map.of("projectId", PROJECT, "workType", TYPE));
        assertEquals(0, records(), "载荷缺 event → 直接返回");
    }

    @Test
    void skipsHooksThatDoNotMatchOrHaveNoUrl() {
        hook("todo.updated", "http://127.0.0.1:1/never-hit", 1);
        hook("", "", 1);

        fire("board.todo.changed", payload("todo.created"));

        assertEquals(0, records(), "事件不匹配 + 空 URL 都不投，也不落记录");
    }

    @Test
    void postsToMatchingHookAndRecordsSuccess() throws Exception {
        HttpServer ok = stub(200, "{\"ok\":true}");
        try {
            hook("", "http://127.0.0.1:" + ok.getAddress().getPort() + "/h", 1);

            fire("board.todo.changed", payload("todo.created"));

            assertEquals(1, records(), "匹配的订阅恰投一次");
            Map<String, Object> record = db.one("select status, detail from pm_webhook_record");
            assertEquals("SUCCESS", record.get("status"));
            assertTrue(record.get("detail").toString().startsWith("SUCCESS HTTP 200"),
                    "投递说明照实落库：" + record);
        } finally {
            ok.stop(0);
        }
    }

    @Test
    void recordsFailedDelivery() throws Exception {
        HttpServer bad = stub(500, "boom");
        try {
            hook("todo.created", "http://127.0.0.1:" + bad.getAddress().getPort() + "/h", 1);

            fire("board.todo.changed", payload("todo.created"));

            Map<String, Object> record = db.one("select status, detail from pm_webhook_record");
            assertEquals("FAILED", record.get("status"));
            assertTrue(record.get("detail").toString().startsWith("FAILED HTTP 500"), "详情带状态码：" + record);
        } finally {
            bad.stop(0);
        }
    }

    @Test
    void disabledHookIsNotConsulted() throws Exception {
        HttpServer ok = stub(200, "{}");
        try {
            hook("", "http://127.0.0.1:" + ok.getAddress().getPort() + "/h", 0);

            fire("board.todo.changed", payload("todo.created"));

            assertEquals(0, records(), "未启用的订阅不投");
        } finally {
            ok.stop(0);
        }
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Map<String, Object> payload(String event) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("event", event);
        payload.put("projectId", PROJECT);
        payload.put("workType", TYPE);
        payload.put("todoId", 7);
        payload.put("key", "P-7");
        return payload;
    }

    private static void fire(String event, Map<String, Object> payload) {
        ScriptContext ctx = new ScriptContext(db);
        ctx.event = event;
        ctx.payload = payload;
        new TodoWebhookHandler().handle(ctx);
    }

    private static void hook(String events, String url, int enabled) {
        db.insert("insert into pm_webhook (project_id, work_type, url, events, secret, enabled,"
                + " create_time, update_time, is_deleted) values (?, ?, ?, ?, null, ?, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)",
                List.of(PROJECT, TYPE, url, events, enabled));
    }

    private static int records() {
        return ((Number) db.one("select count(*) as c from pm_webhook_record").get("c")).intValue();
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
