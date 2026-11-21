package com.bb_docs.hermitix.orbit.spec.frontend;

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
 * 前端用例编辑（{@link FeCaseUpdate}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉两条门：**改的必须是本作用域内的活记录**（别的项目 / 工种 / 已删的一律 1004，不能越权改）；
 * 名字必填（空白 1001）。标签入参为列表时拼成逗号串入库。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class FeCaseUpdateTests {

    private static final long PROJECT = 1L;
    private static final String WORK_TYPE = "frontend";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-frontend.feCaseUpdate.exists")) {
            SqlCatalog.loadText("spec-frontend", Files.readString(
                    Path.of("app/modules/spec-frontend/sql/spec-frontend.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("fe-case-update-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("fe.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/spec-frontend/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from fe_case");
    }

    @Test
    void rejectsMissingRow() {
        assertEquals(1004, code(call(999999L, Map.of("name", "甲"))));
        assertEquals(1004, code(call(addCase(2L, WORK_TYPE, 0), Map.of("name", "甲"))), "别的项目");
        assertEquals(1004, code(call(addCase(PROJECT, "other", 0), Map.of("name", "甲"))), "别的工种");
        assertEquals(1004, code(call(addCase(PROJECT, WORK_TYPE, 1), Map.of("name", "甲"))), "已删");
    }

    @Test
    void rejectsBlankName() {
        long id = addCase(PROJECT, WORK_TYPE, 0);
        assertEquals(1001, code(call(id, Map.of("name", "   "))));
        assertEquals(1001, code(call(id, new LinkedHashMap<>())), "缺 name");
    }

    @Test
    void updatesFieldsAndJoinsTagList() {
        long id = addCase(PROJECT, WORK_TYPE, 0);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "登录页用例");
        body.put("description", "描述");
        body.put("module", "登录");
        body.put("tags", List.of("smoke", "ui"));
        body.put("browser", "chromium");
        body.put("pagePath", "/login");
        body.put("viewport", "1920x1080");

        assertEquals(id, ((Number) data(call(id, body)).get("id")).longValue());
        Map<String, Object> row = db.one("select name, module, tags, browser, page_path as \"pagePath\","
                + " viewport, update_time as \"updateTime\" from fe_case where id = ?", List.of(id));
        assertEquals("登录页用例", row.get("name"));
        assertEquals("登录", row.get("module"));
        assertEquals("smoke,ui", row.get("tags"), "标签列表拼成逗号串");
        assertEquals("chromium", row.get("browser"));
        assertEquals("/login", row.get("pagePath"));
        assertEquals("1920x1080", row.get("viewport"));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long addCase(long projectId, String workType, int deleted) {
        return db.insert("insert into fe_case (project_id, work_type, name, is_deleted)"
                + " values (?, ?, '旧名', ?)", List.of(projectId, workType, deleted));
    }

    private static Object call(long id, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = WORK_TYPE;
        ServerRequest request = new ServerRequest();
        request.method = "PUT";
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("id", String.valueOf(id));
        request.body = new LinkedHashMap<>(body);
        ctx.request = request;
        return new FeCaseUpdate().handle(ctx);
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
