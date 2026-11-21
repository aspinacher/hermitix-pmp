package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 通知渠道的**作用域**（S-78）：GLOBAL / PROJECT，且投递侧按作用域过滤。
 *
 * <p>钉住三件事：① 纯函数 {@link ChannelSupport#scopeMatches} 的边界（载荷缺作用域时 PROJECT 渠道**不命中**，
 * 宁可少发不串项目）；② 建渠道时 PROJECT 必须给 projectId；③ {@link DefectNotifyHandler} 真按作用域挑渠道
 * （EMAIL 未配 SMTP → PENDING，不发真信，正好可单测）。</p>
 */
class ChannelScopeTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("notification.channelCreate.insert")) {
            SqlCatalog.loadText("notification", Files.readString(
                    Path.of("app/modules/notification/sql/notification.sql"), StandardCharsets.UTF_8));
        }
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText(SqlCatalog.KERNEL_SOURCE, Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("channel-scope-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("notif.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        // 内核表：投递 EMAIL 时 Notifier 要读 notify.smtp.*（sys_config）
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/notification/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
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
        db.execute("delete from notification_channel");
    }

    private static ScriptContext ctx(Map<String, Object> body, Map<String, Object> payload) {
        ScriptContext context = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.body = body == null ? new LinkedHashMap<>() : body;
        context.request = request;
        context.payload = payload;
        return context;
    }

    private static int code(Object envelope) {
        Object code = ((Map<?, ?>) envelope).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    private static long seedChannel(String name, String scope, Long projectId, String workType) {
        return db.insert("insert into notification_channel (name, type, enabled, config, scope, project_id, work_type) "
                        + "values (?, 'EMAIL', 1, null, ?, ?, ?)",
                Arrays.asList(name, scope, projectId, workType));
    }

    private static long recordsOf(long channelId) {
        return db.count("select count(*) from notification_record where channel_id = ?", List.of(channelId));
    }

    // ---------- 纯函数：scopeMatches ----------

    @Test
    void globalAlwaysMatches() {
        assertTrue(ChannelSupport.scopeMatches("GLOBAL", null, null, 7L, "performance"));
        assertTrue(ChannelSupport.scopeMatches(null, null, null, 7L, "performance"), "缺省/未知一律按 GLOBAL");
    }

    @Test
    void projectMatchesSameProject() {
        assertTrue(ChannelSupport.scopeMatches("PROJECT", 7L, null, 7L, "performance"), "同项目全类型命中");
        assertTrue(ChannelSupport.scopeMatches("PROJECT", 7L, "performance", 7L, "performance"), "类型也相等命中");
        assertFalse(ChannelSupport.scopeMatches("PROJECT", 7L, "chaos", 7L, "performance"), "类型不等不命中");
        assertFalse(ChannelSupport.scopeMatches("PROJECT", 7L, null, 9L, "performance"), "不同项目不命中");
    }

    /** **载荷缺作用域**时 PROJECT 渠道不命中——宁可少发，也不串项目群发。 */
    @Test
    void projectDoesNotMatchWhenPayloadHasNoScope() {
        assertFalse(ChannelSupport.scopeMatches("PROJECT", 7L, null, null, null));
    }

    // ---------- 建渠道：校验 ----------

    @Test
    void createProjectScopeRequiresProjectId() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "项目渠道");
        body.put("scope", "PROJECT");
        assertEquals(1001, code(new ChannelCreate().handle(ctx(body, null))), "PROJECT 不给 projectId 应被拒");
    }

    @Test
    void createRejectsUnknownScope() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "怪作用域");
        body.put("scope", "TENANT");
        assertEquals(1001, code(new ChannelCreate().handle(ctx(body, null))));
    }

    @Test
    void createAndListSurfaceScopeFields() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "R3渠道");
        body.put("scope", "PROJECT");
        body.put("projectId", 7);
        body.put("workType", "performance");
        new ChannelCreate().handle(ctx(body, null));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows =
                (List<Map<String, Object>>) ((Map<String, Object>) new ChannelList().handle(ctx(null, null))).get("data");
        assertEquals(1, rows.size());
        assertEquals("PROJECT", rows.get(0).get("scope"));
        assertEquals(7L, ((Number) rows.get(0).get("projectId")).longValue());
        assertEquals("performance", rows.get(0).get("workType"));
    }

    @Test
    void globalChannelZeroesProjectFields() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "全局");
        body.put("scope", "GLOBAL");
        body.put("projectId", 7);
        new ChannelCreate().handle(ctx(body, null));
        Map<String, Object> row = db.one("select scope, project_id as \"projectId\", work_type as \"workType\" "
                + "from notification_channel where name = '全局'");
        assertEquals("GLOBAL", row.get("scope"));
        assertNull(row.get("projectId"), "GLOBAL 渠道不该留 projectId");
        assertNull(row.get("workType"));
    }

    // ---------- 投递：按作用域挑渠道 ----------

    @Test
    void defectDeliveryFiltersChannelsByScope() {
        long global = seedChannel("全局", "GLOBAL", null, null);
        long project7 = seedChannel("项目7", "PROJECT", 7L, null);
        long project9 = seedChannel("项目9", "PROJECT", 9L, null);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("defectId", 12);
        payload.put("projectId", 7L);
        payload.put("workType", "performance");
        payload.put("eventType", "TRANSITIONED");
        payload.put("fromStatus", "NEW");
        payload.put("status", "FIXED");
        payload.put("title", "登录偶发失败");
        new DefectNotifyHandler().handle(ctx(null, payload));

        assertEquals(1, recordsOf(global), "GLOBAL 渠道应收到");
        assertEquals(1, recordsOf(project7), "同项目渠道应收到");
        assertEquals(0, recordsOf(project9), "别的项目的渠道不该收到");
    }
}
