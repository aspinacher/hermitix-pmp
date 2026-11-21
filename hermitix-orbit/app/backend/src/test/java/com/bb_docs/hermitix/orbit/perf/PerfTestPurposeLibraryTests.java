package com.bb_docs.hermitix.orbit.perf;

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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **测试目的的「库」**（{@link PerfTestPurposeLibraryHandler}，S-228）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉住四条约定：① 库行 = {@code project_id = 0} 哨兵行，与项目行**同表同 SQL**（复用零新增）；
 * ② 库的幂等种子与项目字典同判据（含软删计数，删光不复活，S-203）；③ 库路由的守卫只认库行
 * ——项目行在库路由下是 1004，库行在项目路由下也是 1004（两个空间互不可见）；④ 「从库选」是
 * **复制**（导入幂等：同名跳过、缺行进 missing）。</p>
 *
 * @author aspinacher
 * @since 2026-11-12
 */
class PerfTestPurposeLibraryTests {

    private static final long PROJECT = 31L;
    private static final String LIB_PATH = "/api/v1/global-test-purposes";
    private static final String PROJ_PATH = "/api/v1/projects/p/performance/test-purposes";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.testPurpose.list")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("test-purpose-library-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("purpose-lib.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        // sys_config 属内核表，种子读它 → 内核建表脚本也要跑
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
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
    void reseed() {
        db.execute("delete from perf_test_purpose");
        db.execute("delete from sys_config where config_key = 'perf.strategy.defaults'");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static ScriptContext ctx(String method, String path, Map<String, Object> body, Long id) {
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        context.project = project;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.path = path;
        request.pathVars = new LinkedHashMap<>();
        if (id != null) {
            request.pathVars.put("id", String.valueOf(id));
        }
        request.body = body == null ? new LinkedHashMap<>() : new LinkedHashMap<>(body);
        context.request = request;
        return context;
    }

    /** 库路由：/api/v1/global-test-purposes（+/{id}）。 */
    private static Object lib(String method, Map<String, Object> body, Long id) {
        return new PerfTestPurposeLibraryHandler().handle(ctx(method, LIB_PATH, body, id));
    }

    /** 项目路由：/api/v1/projects/.../test-purposes（import 分支按路径后缀分派）。 */
    private static Object proj(String method, Map<String, Object> body, Long id, boolean importPath) {
        return new PerfTestPurposeHandler().handle(ctx(method, PROJ_PATH + (importPath ? "/import" : ""), body, id));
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

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object raw) {
        return (List<Map<String, Object>>) env(raw).get("data");
    }

    private static List<Map<String, Object>> projectRows() {
        return list(proj("GET", null, null, false));
    }

    // ── 库的幂等种子 ────────────────────────────────────────────────────

    @Test
    void librarySeedsDefaultsOnce() {
        List<Map<String, Object>> first = list(lib("GET", null, null));
        assertEquals(6, first.size(), "首次打开库种出默认清单");
        assertEquals("基准测试", first.get(0).get("name"));
        // 库行落表为 project_id = 0（哨兵）
        Map<String, Object> row = db.one("select project_id from perf_test_purpose where name = '基准测试'",
                List.of());
        assertEquals(0, ((Number) row.get("project_id")).intValue());
        assertEquals(6, list(lib("GET", null, null)).size(), "再打开不重复种");
    }

    @Test
    void builtinRowsCannotBeDeletedAndCustomRowsAreNotReseeded() {
        lib("GET", null, null);
        // 内置六项**不可删**（库的种子不复活——删光内置 = 库永久为空，故照 builtin 语义拒绝）
        long first = ((Number) list(lib("GET", null, null)).get(0).get("id")).longValue();
        assertEquals(1005, code(lib("DELETE", null, first)), "内置不可删");
        // 自定义行删掉后不触发补种（剩余就是内置六项）
        long custom = ((Number) data(lib("POST", Map.of("name", "自定义甲"), null)).get("id")).longValue();
        assertEquals(Boolean.TRUE, data(lib("DELETE", null, custom)).get("deleted"));
        assertEquals(6, list(lib("GET", null, null)).size(), "自定义已删、内置保留、不补种");
    }

    // ── 库的 CRUD 守卫 ──────────────────────────────────────────────────

    @Test
    void libraryCreateRejectsDuplicateAndTrims() {
        lib("GET", null, null);
        assertEquals(1005, code(lib("POST", Map.of("name", "基准测试"), null)), "与种子同名应冲突");
        Map<String, Object> created = data(lib("POST", Map.of("name", "  浪涌  "), null));
        Map<String, Object> row = db.one("select name, project_id from perf_test_purpose where id = ?",
                List.of(((Number) created.get("id")).longValue()));
        assertEquals("浪涌", row.get("name"), "名字要去空白");
        assertEquals(0, ((Number) row.get("project_id")).intValue(), "新建的也是库行");
    }

    @Test
    void libraryAndProjectRowsAreMutuallyInvisible() {
        // 项目行：项目路由种出来
        proj("GET", null, null, false);
        long projectRowId = ((Number) projectRows().get(0).get("id")).longValue();
        // 库行：库路由种出来
        lib("GET", null, null);
        long libRowId = ((Number) list(lib("GET", null, null)).get(0).get("id")).longValue();

        // 库路由下动项目行 → 1004；项目路由下动库行 → 1004
        assertEquals(1004, code(lib("PUT", Map.of("name", "X"), projectRowId)), "库路由看不见项目行");
        assertEquals(1004, code(lib("DELETE", null, projectRowId)), "库路由删不掉项目行");
        assertEquals(1004, code(proj("DELETE", null, libRowId, false)), "项目路由看不见库行");
    }

    // ── 从库复制（import） ──────────────────────────────────────────────

    @Test
    void importCopiesSkipsAndReportsMissing() {
        lib("GET", null, null);
        List<Map<String, Object>> libRows = list(lib("GET", null, null));
        List<Object> ids = libRows.stream().map(row -> row.get("id")).toList();

        Map<String, Object> first = data(proj("POST", Map.of("ids", ids), null, true));
        assertEquals(6, ((Number) first.get("copied")).intValue(), "首次全量复制");
        assertEquals(0, ((Number) first.get("skipped")).intValue());
        assertEquals(6, projectRows().size(), "项目字典获得副本");
        // 副本带 library_id 追溯列（只作追溯，不作引用）
        Map<String, Object> copy = db.one(
                "select library_id as l from perf_test_purpose where project_id = ? and name = '基准测试'",
                List.of(PROJECT));
        assertTrue(copy.get("l") != null, "副本应带 library_id 追溯列");

        Map<String, Object> again = data(proj("POST", Map.of("ids", ids), null, true));
        assertEquals(0, ((Number) again.get("copied")).intValue(), "重复导入幂等：全跳过");
        assertEquals(6, ((Number) again.get("skipped")).intValue());

        Map<String, Object> withMissing = data(proj("POST", Map.of("ids", List.of(999999)), null, true));
        assertEquals(0, ((Number) withMissing.get("copied")).intValue());
        // 用元素级断言：JDK 的 List.of 不可变列表与 ArrayList 的 equals 不对称，按内容比
        @SuppressWarnings("unchecked")
        List<Object> missing = (List<Object>) withMissing.get("missing");
        assertEquals(1, missing.size(), "缺行如实报告");
        assertEquals(999999, ((Number) missing.get(0)).intValue());
        // 复制的是**项目行**（project_id = PROJECT），且与库行互不影响
        assertEquals(6, projectRows().size());
    }

    @Test
    void importRejectsEmptyIds() {
        assertEquals(1001, code(proj("POST", Map.of(), null, true)), "空 body");
        assertEquals(1001, code(proj("POST", Map.of("ids", List.of()), null, true)), "空 ids");
    }
}
