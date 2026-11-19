package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 通知规则与投递测试的**共用夹具**：真 SQLite + 真 notification / kernel SQL 目录。
 *
 * <p>为什么抽出来：通知的用例分两族——**规则侧**（事件目录、类别归出、渠道订阅的整表替换）与
 * **投递侧**（站内出口 / 外发出口按类别与作用域过滤）。两族共用同一套库与造数助手，
 * 合在一个文件里超 500 行（合规自查 S-210），故把夹具放这里，各测试类只写自己那一族。</p>
 *
 * @author aspinacher
 * @since 2026-11-07
 */
abstract class NotificationTestBase {

    static Database database;
    static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("notification.channelCreate.insert")) {
            SqlCatalog.loadText("notification", Files.readString(
                    Path.of("app/plugins/notification/sql/notification.sql"), StandardCharsets.UTF_8));
        }
        // 站内出口（S-206）经 NotifyKit 落 me_message，需要内核 SQL 目录
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = Path.of("target", "notification-tests").toAbsolutePath();
        Files.createDirectories(root);
        Path file = root.resolve("notif.db");
        Files.deleteIfExists(file);
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + file.toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/notification/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from notification_record");
        db.execute("delete from notification_rule");
        db.execute("delete from notification_channel");
        db.execute("delete from me_message");
        db.execute("delete from me_message_pref");
        db.execute("delete from sys_user");
        db.execute("delete from sys_config");
    }

    // ── 上下文 ──────────────────────────────────────────────────────────

    static ScriptContext ctx(String event, Map<String, Object> body, Map<String, Object> payload) {
        return ctx(event, body, payload, null);
    }

    static ScriptContext ctx(String event, Map<String, Object> body, Map<String, Object> payload, Long id) {
        ScriptContext context = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.body = body == null ? new LinkedHashMap<>() : body;
        if (id != null) {
            request.pathVars.put("id", String.valueOf(id));
        }
        context.request = request;
        context.event = event;
        context.payload = payload;
        return context;
    }

    static int code(Object envelope) {
        Object code = ((Map<?, ?>) envelope).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    // ── 造数 ────────────────────────────────────────────────────────────

    static long seedChannel(String name) {
        return db.insert("insert into notification_channel (name, type, enabled, config, scope) "
                + "values (?, 'EMAIL', 1, null, 'GLOBAL')", List.of(name));
    }

    /** 按作用域建渠道：PROJECT 渠道要带项目 id（{@code workType} 传 null＝该项目全部类型）。 */
    static long seedScopedChannel(String name, String scope, Long projectId, String workType) {
        return db.insert("insert into notification_channel (name, type, enabled, config, scope,"
                        + " project_id, work_type) values (?, 'EMAIL', 1, null, ?, ?, ?)",
                Arrays.asList(name, scope, projectId, workType));
    }

    static void seedRule(long channelId, String code) {
        db.insert("insert into notification_rule (channel_id, event_code) values (?, ?)",
                Arrays.asList(channelId, code));
    }

    static long seedUser(String username) {
        return db.insert("insert into sys_user (username, password, enabled) values (?, 'x', 1)",
                List.of(username));
    }

    static long recordsOf(long channelId) {
        return db.count("select count(*) from notification_record where channel_id = ?", List.of(channelId));
    }

    static String recordMessageOf(long channelId) {
        return String.valueOf(db.one("select message from notification_record where channel_id = ? order by id desc",
                List.of(channelId)).get("message"));
    }

    // ── 载荷 ────────────────────────────────────────────────────────────

    static Map<String, Object> defectPayload(String eventType, long projectId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("defectId", 12);
        payload.put("projectId", projectId);
        payload.put("workType", "functional");
        payload.put("eventType", eventType);
        payload.put("fromStatus", "NEW");
        payload.put("status", "FIXED");
        payload.put("title", "登录偶发失败");
        return payload;
    }

    static Map<String, Object> assignedPayload(long assigneeId, long actorId) {
        Map<String, Object> payload = defectPayload("ASSIGNED", 7L);
        payload.put("assigneeId", assigneeId);
        payload.put("assignee", "bob");
        payload.put("actorId", actorId);
        return payload;
    }

    static Map<String, Object> executionPayload(String status, String operator) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("executionId", 55);
        payload.put("scenarioName", "登录压测");
        payload.put("projectId", 7L);
        payload.put("workType", "performance");
        payload.put("status", status);
        payload.put("reportId", 88);
        payload.put("operator", operator);
        payload.put("errorRate", 0.005);
        payload.put("avgRt", 42.5);
        payload.put("totalSamples", 12000);
        return payload;
    }

    static Map<String, Object> mentionPayload(String from, List<String> mentions) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("todoId", 31);
        payload.put("key", "pay-31");
        payload.put("title", "修登录偶发失败");
        payload.put("from", from);
        payload.put("mentions", mentions);
        payload.put("projectId", 7L);
        payload.put("workType", "functional");
        return payload;
    }

    static long inAppOf(long recipientId) {
        return db.count("select count(*) from me_message where recipient_id = ?", List.of(recipientId));
    }
}
