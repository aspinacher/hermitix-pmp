package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.common.ApiException;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S-15「数据库落表校验」受控只读口:{@link SystemRoutes#dbCheck}。
 *
 * <p>钉住六件事:管理员按 id 查到有效行（found=true）/ 查不到 found=false（code 仍 0）/
 * **软删行 found=false**（is_deleted = 0 过滤——校验的是有效行）/ 白名单外表 1001 /
 * 非数字 id 1001 / 非管理员 403。</p>
 *
 * <p>用**真 SQLite + 内核 kernel.sql + 三个插件 schema**（4 张表分属 testcase / defect /
 * spec-performance）;目录按源守卫加载，防「key 重复」的顺序依赖（ResetPasswordTests 同款教训）。</p>
 *
 * @author aspinacher
 * @since 2026-11-13
 */
class SystemRoutesDbCheckTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.dbcheck.defect")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        assertTrue(SqlCatalog.keys().contains("kernel.dbcheck.defect"), "kernel 目录应含 kernel.dbcheck.defect");
        Path root = TestTemp.dir("db-check-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("dbcheck.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        // 4 张白名单表的 DDL 分属三个插件——全装（空表也要能查，否则 SQL 报错而不是 found=false）
        database.runScript(Files.readString(
                Path.of("app/modules/delivery/db/migration/V204__testcase_init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/defect/db/migration/V1__defect_init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void freshDefects() {
        db.execute("delete from m11_defect");
        db.execute("insert into m11_defect (project_id, work_type, title, is_deleted) values (1, 'functional', '落表校验-有效行', 0)");
        db.execute("insert into m11_defect (project_id, work_type, title, is_deleted) values (1, 'functional', '落表校验-软删行', 1)");
    }

    private long idOf(String title) {
        return ((Number) db.one("select id from m11_defect where title = ?", List.of(title)).get("id")).longValue();
    }

    private ScriptContext context(String table, String id, String role) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("table", table);
        request.pathVars.put("id", id);
        ctx.request = request;
        ctx.user = new LinkedHashMap<>();
        ctx.user.put("roles", role == null ? List.of() : List.of(role));
        return ctx;
    }

    @Test
    void adminFindsInsertedRow() {
        Map<String, Object> payload = SystemRoutes.dbCheck(context("defect", String.valueOf(idOf("落表校验-有效行")), "ADMIN"));
        assertEquals(Boolean.TRUE, payload.get("found"));
        @SuppressWarnings("unchecked")
        Map<String, Object> row = (Map<String, Object>) payload.get("row");
        assertEquals("落表校验-有效行", row.get("title"));
    }

    @Test
    void missingIdReturnsFoundFalse() {
        Map<String, Object> payload = SystemRoutes.dbCheck(context("defect", "99999", "ADMIN"));
        assertEquals(Boolean.FALSE, payload.get("found"));
        assertNull(payload.get("row"));
    }

    @Test
    void softDeletedRowNotFound() {
        Map<String, Object> payload = SystemRoutes.dbCheck(context("defect", String.valueOf(idOf("落表校验-软删行")), "ADMIN"));
        assertEquals(Boolean.FALSE, payload.get("found"), "软删行必须查不到（校验的是有效行）");
    }

    @Test
    void allWhitelistedTablesQueryable() {
        // 其余 3 张白名单表：空表也必须能查（表存在、SQL 可跑）——查不存在行回 found=false 而非报错
        for (String table : List.of("test_case", "perf_scenario", "perf_execution")) {
            Map<String, Object> payload = SystemRoutes.dbCheck(context(table, "1", "ADMIN"));
            assertEquals(Boolean.FALSE, payload.get("found"), table);
        }
    }

    @Test
    void tableOutsideWhitelistRejected() {
        ApiException e = assertThrows(ApiException.class,
                () -> SystemRoutes.dbCheck(context("note", "1", "ADMIN")));
        assertEquals(1001, e.getCode(), "白名单外的表按调用方参数错误拒（1001），不是 500");
    }

    @Test
    void nonNumericIdRejected() {
        ApiException e = assertThrows(ApiException.class,
                () -> SystemRoutes.dbCheck(context("defect", "abc", "ADMIN")));
        assertEquals(1001, e.getCode());
    }

    @Test
    void nonAdminForbidden() {
        ApiException e = assertThrows(ApiException.class,
                () -> SystemRoutes.dbCheck(context("defect", "1", "VIEWER")));
        assertEquals(403, e.getHttpStatus());
    }
}
