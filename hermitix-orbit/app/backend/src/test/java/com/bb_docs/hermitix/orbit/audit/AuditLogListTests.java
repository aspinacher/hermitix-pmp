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
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 审计日志列表 {@link AuditLogList}（`GET /api/v1/audit-logs`）：真 SQLite（插件 `audit_log`）+ 真 SQL 目录。
 *
 * <p>钉三处：一律按 id 倒序（最新在前）；关键词**同时**过 username / action / uri 三列（各占一个占位符）；
 * 库里的 `success` 是 0/1，出参**归一成布尔**——但 null 仍留 null（不是「没记成功与否」硬说成 false）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class AuditLogListTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("audit.auditLogList.list")) {
            SqlCatalog.loadText("audit", Files.readString(
                    Path.of("app/plugins/audit/sql/audit.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("audit-list-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("audit.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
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
    }

    // ── 列表 ────────────────────────────────────────────────────────────

    @Test
    void listIsNewestFirstAndNormalizesSuccess() {
        addLog("alice", "查询", "/api/v1/audit-logs", 1);
        addLog("bob", "删除", "/api/v1/defects", 0);
        addLog("carol", "登录", "/api/v1/auth/login", null);

        Map<String, Object> page = page(get(null));
        assertEquals(3, ((Number) page.get("total")).intValue());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) page.get("list");
        assertEquals(3, rows.size());
        assertEquals("carol", rows.get(0).get("username"), "id 倒序：最新在前");
        assertEquals(Boolean.FALSE, rows.get(1).get("success"), "0 → false");
        assertEquals(Boolean.TRUE, rows.get(2).get("success"), "1 → true");
        assertNull(rows.get(0).get("success"), "没记成功与否就留 null，不硬说成 false");
    }

    @Test
    void keywordMatchesUsernameActionOrUri() {
        addLog("alice", "查询", "/api/v1/audit-logs", 1);
        addLog("bob", "删除", "/api/v1/defects", 1);

        assertEquals(1, total(get(Map.of("keyword", "alice"))), "命用户名");
        assertEquals(1, total(get(Map.of("keyword", "删除"))), "命动作");
        assertEquals(1, total(get(Map.of("keyword", "defects"))), "命 URI");
        assertEquals(0, total(get(Map.of("keyword", "查无此词"))), "都不命中即空");
    }

    @Test
    void pagingSlicesByPageNumAndPageSize() {
        addLog("u1", "查询", "/a", 1);
        addLog("u2", "查询", "/b", 1);
        addLog("u3", "查询", "/c", 1);

        Map<String, Object> first = page(get(params(1, 2)));
        assertEquals(3, ((Number) first.get("total")).intValue(), "total 是全量");
        assertEquals(2, ((Number) first.get("pageSize")).intValue());
        assertEquals(2, ((List<?>) first.get("list")).size());

        Map<String, Object> second = page(get(params(2, 2)));
        assertEquals(1, ((List<?>) second.get("list")).size(), "第二页取剩下的一条");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Map<String, String> params(int pageNum, int pageSize) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("pageNum", String.valueOf(pageNum));
        params.put("pageSize", String.valueOf(pageSize));
        return params;
    }

    private static void addLog(String username, String action, String uri, Integer success) {
        db.insert("insert into audit_log (username, module, action, method, uri, ip, success, duration_ms,"
                        + " detail, create_time) values (?, 'm', ?, 'GET', ?, '1.2.3.4', ?, 5, null, ?)",
                Arrays.asList(username, action, uri, success, Timestamps.now()));
    }

    private static Object get(Map<String, String> params) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        request.pathVars = new LinkedHashMap<>();
        request.params = new LinkedHashMap<>();
        if (params != null) {
            request.params.putAll(params);
        }
        request.body = new LinkedHashMap<>();
        ctx.request = request;
        return new AuditLogList().handle(ctx);
    }

    private static int total(Object raw) {
        return ((Number) page(raw).get("total")).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> page(Object raw) {
        return (Map<String, Object>) ((Map<String, Object>) raw).get("data");
    }
}
