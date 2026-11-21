package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 通知渠道 CRUD 家族（{@link ChannelCreate} / {@link ChannelUpdate} / {@link ChannelDelete} /
 * {@link ChannelList} / {@link ChannelDetail}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉四处：名字**全局唯一**（1005）、类型只认 EMAIL / WEBHOOK、作用域只认 GLOBAL / PROJECT 且
 * **PROJECT 必须给 projectId**（GLOBAL 时把 project/work 归零）；**更新只动请求体里出现的字段**
 * （config 缺省＝保留、带了＝整体替换）；**config 里的敏感键（secret/token/password）对外一律掩码**。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class ChannelHandlersTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("notification.channelCreate.insert")) {
            SqlCatalog.loadText("notification", Files.readString(
                    Path.of("app/modules/notification/sql/notification.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("channel-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("notify.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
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
        db.execute("delete from notification_channel");
    }

    // ── 新建 ────────────────────────────────────────────────────────────

    @Test
    void createValidatesNameTypeAndScope() {
        assertEquals(1001, code(create(Map.of("name", "   "))), "空名");
        assertEquals(1001, code(create(Map.of("name", "乙", "type", "SMS"))), "非法类型");
        assertEquals(1001, code(create(Map.of("name", "乙", "scope", "TEAM"))), "非法作用域");
        assertEquals(1001, code(create(Map.of("name", "乙", "scope", "PROJECT"))), "PROJECT 缺 projectId");

        createOk(Map.of("name", "甲", "config", Map.of("url", "http://x")));
        assertEquals(1005, code(create(Map.of("name", "甲"))), "撞名");
    }

    @Test
    void createDefaultsAndScopeFields() {
        long global = createOk(Map.of("name", "全局", "scope", "PROJECT", "projectId", 5, "workType", "perf"));
        Map<String, Object> row = db.one("select type, enabled, scope, project_id as p, work_type as w"
                + " from notification_channel where id = ?", List.of(global));
        assertEquals("EMAIL", row.get("type"), "类型缺省 EMAIL");
        assertEquals(1, ((Number) row.get("enabled")).intValue(), "缺省启用");
        assertEquals("PROJECT", row.get("scope"));
        assertEquals(5, ((Number) row.get("p")).intValue());
        assertEquals("perf", row.get("w"));

        long plain = createOk(Map.of("name", "纯全局"));
        Map<String, Object> row2 = db.one("select scope, project_id as p, work_type as w from notification_channel"
                + " where id = ?", List.of(plain));
        assertEquals("GLOBAL", row2.get("scope"), "缺省 GLOBAL");
        assertNull(row2.get("p"));
        assertNull(row2.get("w"));
    }

    // ── 更新（只动出现的字段）────────────────────────────────────────────

    @Test
    void updateOnlyTouchesPresentFields() {
        long id = createOk(Map.of("name", "甲", "type", "EMAIL", "config", Map.of("url", "http://a")));

        assertEquals(1004, code(update(999999L, Map.of("name", "乙"))), "改不存在的");
        assertEquals(1001, code(update(id, Map.of("name", "  "))), "空名");
        assertEquals(1001, code(update(id, Map.of("type", "SMS"))), "非法类型");

        update(id, Map.of("name", "甲改"));   // 只改名字，config 应保留
        Map<String, Object> row = db.one("select name, type, config from notification_channel where id = ?", List.of(id));
        assertEquals("甲改", row.get("name"));
        assertEquals("EMAIL", row.get("type"), "未提交的 type 不动");
        assertTrue(row.get("config").toString().contains("http://a"), "未提交的 config 保留原值");

        update(id, Map.of("config", Map.of()));   // 带 config（{}）= 整体替换为空
        assertEquals("{}", db.one("select config from notification_channel where id = ?", List.of(id)).get("config"));
    }

    @Test
    void updateScopeGroupRewritesAllThree() {
        long id = createOk(Map.of("name", "甲", "scope", "PROJECT", "projectId", 5, "workType", "perf"));

        update(id, Map.of("scope", "GLOBAL"));   // 只给 scope：project/work 一起归零
        Map<String, Object> row = db.one("select scope, project_id as p, work_type as w from notification_channel"
                + " where id = ?", List.of(id));
        assertEquals("GLOBAL", row.get("scope"));
        assertNull(row.get("p"), "半新半旧状态被避免：project 一起清");
        assertNull(row.get("w"));
    }

    // ── 详情 / 列表（掩码）───────────────────────────────────────────────

    @Test
    void detailAndListMaskSecrets() {
        long id = createOk(Map.of("name", "告警", "config",
                Map.of("url", "http://hook", "password", "p@ss", "token", "t0k")));

        Map<String, Object> detail = data(run(new ChannelDetail(), id, null));
        assertEquals(true, detail.get("enabled"), "enabled 归一为布尔");
        @SuppressWarnings("unchecked")
        Map<String, Object> masked = (Map<String, Object>) detail.get("config");
        assertEquals("******", masked.get("password"), "敏感键掩码");
        assertEquals("******", masked.get("token"));
        assertEquals("http://hook", masked.get("url"), "非敏感键原样");

        List<Map<String, Object>> rows = rows(run(new ChannelList(), null, null));
        assertEquals(1, rows.size());
        assertEquals(1004, code(run(new ChannelDetail(), 999999L, null)), "详情不存在");

        assertEquals(true, data(run(new ChannelDelete(), id, null)).get("deleted"));
        assertEquals(1004, code(run(new ChannelDelete(), id, null)), "重复删即 1004");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long createOk(Map<String, Object> body) {
        return ((Number) data(run(new ChannelCreate(), null, body)).get("id")).longValue();
    }

    private static Object create(Map<String, Object> body) {
        return run(new ChannelCreate(), null, body);
    }

    private static Object update(long id, Map<String, Object> body) {
        return run(new ChannelUpdate(), id, body);
    }

    private static Object run(ApiHandler handler, Long id, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars = new LinkedHashMap<>();
        if (id != null) {
            request.pathVars.put("id", String.valueOf(id));
        }
        request.body = new LinkedHashMap<>();
        if (body != null) {
            request.body.putAll(body);
        }
        ctx.request = request;
        return handler.handle(ctx);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object raw) {
        return (List<Map<String, Object>>) env(raw).get("data");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> env(Object raw) {
        return (Map<String, Object>) raw;
    }

    private static int code(Object raw) {
        Object code = env(raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) env(raw).get("data");
    }
}
