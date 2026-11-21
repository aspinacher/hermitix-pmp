package com.bb_docs.hermitix.orbit.chaos;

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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 混沌演练场景 + 首页（{@link ChaosScenarioHandler} / {@link ChaosHome}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉四件事：场景**按项目 × 工作类型隔离**——越界返回 **1003（无权）** 而非 1004（先确认存在再看归属）；
 * 建 / 改时**必需项齐全**（名称、故障类型、目标类型、目标、稳态假设、爆炸半径 ≥1），故障类型**必须在模板库里**；
 * 同名（同项目 × 工作类型）→ 1005；删除**软删并改写 name 释放唯一键**，目标一并软删。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class ChaosScenarioTests {

    private static final long PROJECT = 1L;
    private static final String TYPE = "functional";
    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("chaos.scenario.list")) {
            SqlCatalog.loadText("chaos", Files.readString(
                    Path.of("app/modules/chaos/sql/chaos.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("chaos-scenario-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("chaos.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/chaos/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from chaos_scenario_target");
        db.execute("delete from chaos_scenario");
        db.execute("delete from chaos_fault_template");
        db.execute("insert into chaos_fault_template (fault_type, fault_name, enabled, is_deleted)"
                + " values ('cpu', 'CPU 满载', 1, 0)");
    }

    @Test
    void createValidatesEveryRequiredField() {
        assertEquals(1001, code(post(null, body(null, "cpu"))), "缺名称");
        assertEquals(1001, code(post(null, body("场景", null))), "缺故障类型");
        assertEquals(1001, code(post(null, body("场景", "nope"))), "故障类型不在模板库");
        Map<String, Object> noTargetType = body("场景", "cpu");
        noTargetType.remove("targetType");
        assertEquals(1001, code(post(null, noTargetType)));
        Map<String, Object> noTargets = body("场景", "cpu");
        noTargets.remove("targetIds");
        assertEquals(1001, code(post(null, noTargets)));
        Map<String, Object> noSteady = body("场景", "cpu");
        noSteady.remove("steadyState");
        assertEquals(1001, code(post(null, noSteady)));
        Map<String, Object> tiny = body("场景", "cpu");
        tiny.put("blastRadius", 0);
        assertEquals(1001, code(post(null, tiny)), "爆炸半径 <1");

        long id = createOk("场景", "cpu");
        assertEquals(1005, code(post(null, body("场景", "cpu"))), "同项目 × 工作类型同名");

        List<Map<String, Object>> rows = list(TYPE);
        assertEquals(1, rows.size());
        assertEquals(0, ((Number) rows.get(0).get("targetCount")).intValue());
        assertEquals("cpu", rows.get(0).get("faultType"));

        Map<String, Object> d = data(new ChaosScenarioHandler().handle(ctx(TYPE, "GET", id, null, null)));
        assertEquals("场景", d.get("name"));
        assertEquals("cpu", d.get("faultType"));
        assertEquals("屏占比正常", d.get("steadyState"));
        assertTrue(((List<?>) d.get("targets")).isEmpty(), "无目标");
    }

    @Test
    void createWithTargetsSkipsInvalidEntries() {
        Map<String, Object> b = body("带目标", "cpu");
        b.put("targets", List.of(
                Map.of("targetType", "HOST", "targetId", 1, "targetName", "h1"),
                Map.of("targetType", "", "targetId", 2),
                Map.of("targetType", "HOST")));
        long id = createOkBody(b);

        Map<String, Object> d = data(new ChaosScenarioHandler().handle(ctx(TYPE, "GET", id, null, null)));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> targets = (List<Map<String, Object>>) d.get("targets");
        assertEquals(1, targets.size(), "空类型 / 无 targetId 的条目被跳过");
        assertEquals("HOST", targets.get(0).get("targetType"));
        assertEquals(1L, ((Number) targets.get(0).get("targetId")).longValue());
        assertEquals(1, ((Number) list(TYPE).get(0).get("targetCount")).intValue());
    }

    @Test
    void updateDeleteAreScopedByWorkType() {
        long id = createOk("场景", "cpu");
        long other = createOk("别的", "cpu"); // 同项目、同类型、不同名

        assertEquals(1004, code(new ChaosScenarioHandler().handle(
                ctx(TYPE, "PUT", 999999L, null, body("改名", "cpu")))), "不存在");
        assertEquals(1003, code(new ChaosScenarioHandler().handle(
                ctx("api", "PUT", id, null, body("改名", "cpu")))), "别的工作类型改不动");
        assertEquals(1003, code(new ChaosScenarioHandler().handle(
                ctx("api", "GET", id, null, null))), "别的工作类型看不到详情");
        assertEquals(1004, code(new ChaosScenarioHandler().handle(ctx(TYPE, "GET", 999999L, null, null))));

        Map<String, Object> renamed = body("场景改", "cpu");
        renamed.put("blastRadius", 3);
        assertEquals(id, ((Number) data(new ChaosScenarioHandler().handle(
                ctx(TYPE, "PUT", id, null, renamed))).get("id")).longValue());
        assertEquals("场景改", field(id, "name"));
        assertEquals(3, intField(id, "blast_radius"));

        assertEquals(1003, code(new ChaosScenarioHandler().handle(ctx("api", "DELETE", id, null, null))), "越权删");
        assertEquals(true, data(new ChaosScenarioHandler().handle(ctx(TYPE, "DELETE", id, null, null))).get("deleted"));
        assertTrue(String.valueOf(field(id, "name")).contains("#deleted#"), "软删改写 name");
        assertEquals(1, intField(id, "is_deleted"));
        assertEquals(1, list(TYPE).size(), "列表只剩别的");
        assertEquals(1004, code(new ChaosScenarioHandler().handle(ctx(TYPE, "DELETE", id, null, null))),
                "删后再删 → 1004");
    }

    @Test
    void homeReportsPlannedModule() {
        Map<String, Object> d = data(new ChaosHome().handle(ctx(TYPE, "GET", null, null, null)));
        assertEquals("PLANNED", d.get("status"));
        assertTrue(String.valueOf(d.get("module")).contains("混沌"));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Map<String, Object> body(String name, String faultType) {
        Map<String, Object> b = new LinkedHashMap<>();
        if (name != null) {
            b.put("name", name);
        }
        if (faultType != null) {
            b.put("faultType", faultType);
        }
        b.put("targetType", "HOST");
        b.put("targetIds", "1,2");
        b.put("steadyState", "屏占比正常");
        return b;
    }

    private static Object post(String workType, Map<String, Object> body) {
        return new ChaosScenarioHandler().handle(ctx(workType == null ? TYPE : workType, "POST", null, null, body));
    }

    private static long createOk(String name, String faultType) {
        return ((Number) data(post(TYPE, body(name, faultType))).get("id")).longValue();
    }

    private static long createOkBody(Map<String, Object> body) {
        return ((Number) data(post(TYPE, body)).get("id")).longValue();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(String workType) {
        return (List<Map<String, Object>>) ((Map<String, Object>)
                new ChaosScenarioHandler().handle(ctx(workType, "GET", null, null, null))).get("data");
    }

    private static Object field(long id, String column) {
        return db.one("select " + column + " from chaos_scenario where id = ?", List.of(id)).get(column);
    }

    private static int intField(long id, String column) {
        return ((Number) field(id, column)).intValue();
    }

    private static ScriptContext ctx(String workType, String method, Long id, Map<String, Object> params,
                                     Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = workType;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        ctx.user = user;
        ServerRequest request = new ServerRequest();
        request.method = method;
        Map<String, String> pathVars = new LinkedHashMap<>();
        if (id != null) {
            pathVars.put("id", String.valueOf(id));
        }
        request.pathVars = pathVars;
        request.params = new LinkedHashMap<>();
        request.body = body == null ? new LinkedHashMap<>() : body;
        ctx.request = request;
        return ctx;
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
