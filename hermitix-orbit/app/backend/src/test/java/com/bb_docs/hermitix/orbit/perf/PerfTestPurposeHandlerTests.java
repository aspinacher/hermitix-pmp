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
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 项目的**测试目的字典**（{@link PerfTestPurposeHandler}，S-100）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉住「**幂等种子**」这条关键约定：本项目字典为空时首次打开才种默认清单（值取 `sys_config` 的
 * `perf.strategy.defaults`，缺失回落内置），项目自己删光过也**不再补**——否则用户的自定义会被反复覆盖。
 * 另钉 CRUD 的四个拒绝分支（空名 1001 / 同名 1005 / 不存在 1004）与「软删把名字释放出来」。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class PerfTestPurposeHandlerTests {

    private static final long PROJECT = 21L;

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.testPurpose.list")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/plugins/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("test-purpose-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("purpose.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        // sys_config 属内核表，种子读它 → 内核建表脚本也要跑
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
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

    private static ScriptContext ctx(String method, Map<String, Object> body) {
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        context.project = project;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.pathVars = new LinkedHashMap<>();
        request.body = body == null ? new LinkedHashMap<>() : new LinkedHashMap<>(body);
        context.request = request;
        return context;
    }

    private static Object call(String method, Map<String, Object> body) {
        return call(method, body, null);
    }

    private static Object call(String method, Map<String, Object> body, Long id) {
        ScriptContext context = ctx(method, body);
        if (id != null) {
            context.request.pathVars.put("id", String.valueOf(id));
        }
        return new PerfTestPurposeHandler().handle(context);
    }

    // ── 幂等种子 ────────────────────────────────────────────────────────

    @Test
    void listSeedsDefaultChecklistOnlyOnce() {
        List<Map<String, Object>> first = list(call("GET", null));
        assertEquals(6, first.size(), "首次打开种出默认清单");
        assertEquals("基准测试", first.get(0).get("name"));
        assertEquals(0, ((Number) first.get(0).get("orderIndex")).intValue());

        assertEquals(6, list(call("GET", null)).size(), "再打开不重复种");
    }

    @Test
    void seedValuesComeFromSysConfig() {
        db.execute("insert into sys_config (config_key, config_value) values ('perf.strategy.defaults', '甲,乙')",
                List.of());
        List<Map<String, Object>> rows = list(call("GET", null));
        assertEquals(List.of("甲", "乙"), rows.stream().map(row -> String.valueOf(row.get("name"))).toList());
    }

    @Test
    void deletedAllIsNotReseeded() {
        call("GET", null);   // 先种出来
        for (Map<String, Object> row : list(call("GET", null))) {
            call("DELETE", null, ((Number) row.get("id")).longValue());
        }
        assertEquals(0, list(call("GET", null)).size(), "删光后不再补种（可能是刻意自定义）");
    }

    // ── 新建 ────────────────────────────────────────────────────────────

    @Test
    void createAppendsOrderAndRejectsBadInput() {
        call("GET", null);   // 种出 order_index 0..5

        assertEquals(1001, code(call("POST", Map.of())), "空 body 无名字");
        assertEquals(1001, code(call("POST", Map.of("name", "   "))), "全空白名字");
        assertEquals(1005, code(call("POST", Map.of("name", "基准测试"))), "与种子同名应冲突");

        Map<String, Object> created = data(call("POST", Map.of("name", "  混沌测试  ", "description", "打乱")));
        long id = ((Number) created.get("id")).longValue();
        Map<String, Object> row = db.one("select name, description, order_index as o from perf_test_purpose where id = ?",
                List.of(id));
        assertEquals("混沌测试", row.get("name"), "名字要去空白");
        assertEquals("打乱", row.get("description"));
        assertEquals(6, ((Number) row.get("o")).intValue(), "排序接在最大值之后");
    }

    // ── 修改 / 删除 ─────────────────────────────────────────────────────

    @Test
    void updateGuardsAndApplies() {
        call("GET", null);
        long first = ((Number) list(call("GET", null)).get(0).get("id")).longValue();

        assertEquals(1004, code(call("PUT", Map.of("name", "X"), 999999L)), "不存在");
        assertEquals(1001, code(call("PUT", Map.of("name", ""), first)), "空名");
        // 改成另一个已存在的名字 → 冲突
        assertEquals(1005, code(call("PUT", Map.of("name", "负载测试"), first)));

        // 保持自己原名不算冲突
        assertEquals(0, code(call("PUT", Map.of("name", "基准测试", "description", "新说明"), first)));
        Map<String, Object> row = db.one("select name, description from perf_test_purpose where id = ?", List.of(first));
        assertEquals("基准测试", row.get("name"));
        assertEquals("新说明", row.get("description"));
    }

    @Test
    void removeSoftDeletesAndReleasesName() {
        call("GET", null);
        long first = ((Number) list(call("GET", null)).get(0).get("id")).longValue();

        assertEquals(1004, code(call("DELETE", null, 999999L)), "不存在");
        assertEquals(Boolean.TRUE, data(call("DELETE", null, first)).get("deleted"));
        assertNull(db.one("select id from perf_test_purpose where id = ? and is_deleted = 0", List.of(first)),
                "软删后列表口径里不应再有它");
        // 名字释放出来：可以再建一个同名的
        assertEquals(0, code(call("POST", Map.of("name", "基准测试"))), "软删掉的名字可再用");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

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
}
