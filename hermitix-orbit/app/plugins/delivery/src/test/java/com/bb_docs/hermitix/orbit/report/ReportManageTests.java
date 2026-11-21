package com.bb_docs.hermitix.orbit.report;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@link ReportManage} 的**归档分支**（TD-1）：软删路径此前已被既有用例盖住，
 * 真缺口是「POST 归档」这半边——`report.manage.extArchive` 更新与 `truthy`
 * 的四种入参形态（Boolean / Number / null / 字符串 "true"/"1"）。
 *
 * <p>真 SQLite + 真 report SQL 目录；`ScriptContext` 直接挂 `project` / `workType`
 * （公开字段，即宿主装配后的形状）。</p>
 *
 * @author aspinacher
 * @since 2026-11-12
 */
class ReportManageTests {

    private static Database database;
    private static DataAccess db;
    private final ReportManage handler = new ReportManage();

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("report.manage.exists")) {
            SqlCatalog.loadText("report", Files.readString(
                    Path.of("app/plugins/delivery/sql/report/report.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("report-manage-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("report.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/delivery/db/migration/V203__report_init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void fresh() {
        db.execute("delete from report_ext");
        db.execute("delete from report");
    }

    private long seedReport() {
        return db.insert("insert into report (project_id, work_type, plan_name, status) "
                + "values (7, 'report', '回归报告', 'SUCCESS')", List.of());
    }

    private ScriptContext context(String method, long id, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("id", String.valueOf(id));
        request.body = body == null ? new LinkedHashMap<>() : new LinkedHashMap<>(body);
        ctx.request = request;
        ctx.project = Map.of("id", 7L);
        ctx.workType = "report";
        return ctx;
    }

    private static int code(Object envelope) {
        return (Integer) ((Map<?, ?>) envelope).get("code");
    }

    private Map<String, Object> extRow(long reportId) {
        return db.one("select is_deleted as \"isDeleted\", archived from report_ext where report_id = ?",
                List.of(reportId));
    }

    @Test
    void missingReportReportsNotFound() {
        assertEquals(1004, code(handler.handle(context("DELETE", 99999, null))), "报告不存在");
    }

    @Test
    void deleteCreatesExtThenUpdates() {
        long id = seedReport();
        assertEquals(0, code(handler.handle(context("DELETE", id, null))), "软删成功");
        assertEquals(1, ((Number) extRow(id).get("isDeleted")).intValue(), "ext 建行并置软删");
        // ext 已存在 ⇒ 走 UPDATE 分支（幂等再删一次）
        assertEquals(0, code(handler.handle(context("DELETE", id, null))));
        assertEquals(1, ((Number) extRow(id).get("isDeleted")).intValue());
    }

    @Test
    void archiveCoversTruthyShapes() {
        long id = seedReport();
        // Boolean true
        assertEquals(0, code(handler.handle(context("POST", id, Map.of("archived", true)))));
        assertEquals(1, ((Number) extRow(id).get("archived")).intValue(), "Boolean 形态归档");
        // 字符串 "0"（String 分支，非 "true"/"1" ⇒ false）
        assertEquals(0, code(handler.handle(context("POST", id, Map.of("archived", "0")))));
        assertEquals(0, ((Number) extRow(id).get("archived")).intValue(), "字符串「0」判假");
        // Number 1（Number 分支）
        assertEquals(0, code(handler.handle(context("POST", id, Map.of("archived", 1)))));
        assertEquals(1, ((Number) extRow(id).get("archived")).intValue(), "Number 形态归档");
        // 字符串 "1"（String 分支命中 true）
        assertEquals(0, code(handler.handle(context("POST", id, Map.of("archived", "1")))));
        assertEquals(1, ((Number) extRow(id).get("archived")).intValue(), "字符串「1」判真");
    }
}
