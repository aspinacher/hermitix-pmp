package com.bb_docs.hermitix.orbit.audit;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.common.Timestamps;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 审计日志清理 {@link AuditPurge}（`POST /api/v1/audit-logs/purge`）：真 SQLite（插件 `audit_log` +
 * 内核 `sys_config`）+ 真 SQL 目录。
 *
 * <p>钉保留期的**取值次序**：请求体 `days` → 基础配置 `audit.retention.days` → 默认 180；`days &lt; 1` 直接 1001
 * （一条都不删）。截止时间与 `create_time` 走同一个 {@link Timestamps}，否则字符串比大小会错。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class AuditPurgeTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("audit.auditPurge.delete")) {
            SqlCatalog.loadText("audit", Files.readString(
                    Path.of("app/plugins/audit/sql/audit.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("audit-purge-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("purge.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/audit/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from audit_log");
        db.execute("delete from sys_config");
    }

    // ── 清理 ────────────────────────────────────────────────────────────

    @Test
    void purgeDeletesRowsOlderThanBodyDays() {
        addLogDaysAgo(200);
        addLogDaysAgo(10);

        Map<String, Object> out = data(post(Map.of("days", 180)));
        assertEquals(1, ((Number) out.get("deleted")).intValue(), "只删 200 天前那条");
        assertNotNull(out.get("before"), "带回截止时间");
        assertEquals(1, count(), "10 天前的留下");
    }

    @Test
    void daysFromConfigWhenBodyAbsent() {
        setConfig("audit.retention.days", "30");
        addLogDaysAgo(40);
        addLogDaysAgo(10);

        assertEquals(1, ((Number) data(post(null)).get("deleted")).intValue(), "按配置 30 天");
        assertEquals(1, count());
    }

    @Test
    void defaultsTo180WhenNeitherGiven() {
        addLogDaysAgo(200);
        addLogDaysAgo(100);

        assertEquals(1, ((Number) data(post(null)).get("deleted")).intValue(), "没配就用默认 180");
        assertEquals(1, count());
    }

    @Test
    void bodyDaysWinsOverConfig() {
        setConfig("audit.retention.days", "30");
        addLogDaysAgo(10);

        assertEquals(1, ((Number) data(post(Map.of("days", 5))).get("deleted")).intValue(),
                "请求体 5 天压过配置 30 天");
        assertEquals(0, count());
    }

    @Test
    void numericStringDaysAccepted() {
        addLogDaysAgo(40);
        assertEquals(1, ((Number) data(post(Map.of("days", "30"))).get("deleted")).intValue(),
                "字符串数字也能解析");
    }

    @Test
    void rejectsDaysBelowOneAndDeletesNothing() {
        addLogDaysAgo(200);
        assertEquals(1001, code(post(Map.of("days", 0))), "0 天");
        assertEquals(1001, code(post(Map.of("days", -5))), "负天数");
        assertEquals(1, count(), "被拒时一条都不删");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static void addLogDaysAgo(int days) {
        db.insert("insert into audit_log (username, module, action, method, uri, ip, success, duration_ms,"
                        + " detail, create_time) values ('u', 'm', 'a', 'GET', '/x', '1.1.1.1', 1, 1, null, ?)",
                Arrays.asList(Timestamps.plusMinutes(-1440L * days)));
    }

    private static void setConfig(String key, String value) {
        db.insert("insert into sys_config (config_key, config_value) values (?, ?)", Arrays.asList(key, value));
    }

    private static long count() {
        return ((Number) db.one("select count(1) as c from audit_log").get("c")).longValue();
    }

    private static Object post(Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars = new LinkedHashMap<>();
        request.params = new LinkedHashMap<>();
        request.body = new LinkedHashMap<>();
        if (body != null) {
            request.body.putAll(body);
        }
        ctx.request = request;
        return new AuditPurge().handle(ctx);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) ((Map<String, Object>) raw).get("data");
    }

    private static int code(Object raw) {
        Object code = ((Map<String, Object>) raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }
}
