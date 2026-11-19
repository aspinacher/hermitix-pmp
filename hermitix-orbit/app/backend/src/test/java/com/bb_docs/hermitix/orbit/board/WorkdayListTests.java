package com.bb_docs.hermitix.orbit.board;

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
 * 工作日覆盖设置（{@link WorkdayList}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉三件事：写入前的两道门（日期须 `YYYY-MM-DD`、kind 只认 `WORKDAY` / `REST`，否则 1001）；
 * **按日期 upsert**——同一天再存是改而非插（法定节假日调整时不会堆重复行）；`GET` 可按 `?year=` 只取某年。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class WorkdayListTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("project-board.workday.getByDate")) {
            SqlCatalog.loadText("project-board", Files.readString(
                    Path.of("app/plugins/project-board/sql/project-board.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("workday-list-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("workday.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
        db.execute("delete from pm_workday");
    }

    @Test
    void postRejectsBadDate() {
        assertEquals(1001, code(post(Map.of("kind", "REST"))), "缺日期");
        assertEquals(1001, code(post(Map.of("date", "2026/01/01", "kind", "REST"))), "格式不对");
    }

    @Test
    void postRejectsBadKind() {
        assertEquals(1001, code(post(Map.of("date", "2026-01-01"))), "缺 kind");
        assertEquals(1001, code(post(Map.of("date", "2026-01-01", "kind", "HOLIDAY"))), "未知 kind");
    }

    @Test
    void postUpsertsByDate() {
        Map<String, Object> first = data(post(Map.of("date", "2026-05-01", "kind", "WORKDAY", "name", "补班")));
        assertEquals("2026-05-01", first.get("date"));
        assertEquals("WORKDAY", first.get("kind"));

        data(post(Map.of("date", "2026-05-01", "kind", "REST")));
        assertEquals(1, ((Number) db.one("select count(1) as c from pm_workday").get("c")).intValue(),
                "同一天再存是改不是插");
        assertEquals("REST", db.one("select kind from pm_workday where work_date = '2026-05-01'").get("kind"));
    }

    @Test
    void getListsAllAndFiltersByYear() {
        post(Map.of("date", "2026-01-01", "kind", "REST"));
        post(Map.of("date", "2026-05-01", "kind", "WORKDAY"));
        post(Map.of("date", "2025-12-31", "kind", "REST"));

        assertEquals(3, rows(get(null)).size(), "不带 year 全给");
        List<Map<String, Object>> y2026 = rows(get(Map.of("year", "2026")));
        assertEquals(2, y2026.size(), "只取 2026");
        assertEquals("2026-01-01", y2026.get(0).get("date"), "按日期升序");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Object post(Map<String, Object> body) {
        return call("POST", body, null);
    }

    private static Object get(Map<String, String> params) {
        return call("GET", null, params);
    }

    private static Object call(String method, Map<String, Object> body, Map<String, String> params) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.pathVars = new LinkedHashMap<>();
        if (body != null) {
            request.body = new LinkedHashMap<>(body);
        }
        if (params != null) {
            request.params.putAll(params);
        }
        ctx.request = request;
        return new WorkdayList().handle(ctx);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> env(Object raw) {
        return (Map<String, Object>) raw;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object raw) {
        return (List<Map<String, Object>>) env(raw).get("data");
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
