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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 场景编排的**执行入口**（{@link PerfPlanRun}）——TD-1 点名类（92/93 行未覆盖）。
 *
 * <p>这类 handler 的价值全在**五个拒绝分支**：多引擎并发（V2-1）未就位前，
 * 「场景间并行」与「场景内脚本并行」都必须**显式拒绝**而不是静默串行——
 * 静默串行会让用户以为按编排跑了，实际少跑一半压力。五个拒绝路径中有四个不碰执行机，所以能在单测里整条跑通。</p>
 */
class PerfPlanRunTests {

    private static final long PROJECT = 7L;
    private static final String TYPE = "performance";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.plan.getIdName")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("plan-run-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("planrun.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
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
    void freshScope() {
        db.execute("delete from perf_orch_scene");
        db.execute("delete from perf_plan_group");
        db.execute("delete from perf_plan_run");
        db.execute("delete from perf_plan");
        db.execute("delete from perf_plan_step_group");
        db.execute("delete from perf_plan_step");
        db.execute("delete from perf_execution_group");
        db.execute("delete from perf_execution_option");
        db.execute("delete from perf_execution");
    }

    private static ScriptContext ctx(String method, Map<String, String> pathVars) {
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        context.project = project;
        context.workType = TYPE;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        context.user = user;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.pathVars = pathVars == null ? new LinkedHashMap<>() : pathVars;
        request.body = new LinkedHashMap<>();
        context.request = request;
        return context;
    }

    private static Map<String, String> vars(long planId) {
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("id", String.valueOf(planId));
        return vars;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    private static int code(Object envelope) {
        return ((Number) ((Map<String, Object>) envelope).get("code")).intValue();
    }

    private static long createPlan() {
        return db.insert("insert into perf_plan (project_id, work_type, name, trigger_type, status, creator,"
                + " create_time) values (?, ?, ?, 'MANUAL', 'DRAFT', 'alice', '2026-11-02')",
                List.of(PROJECT, TYPE, "冒烟编排"));
    }

    private static long createScene(String name, int scriptParallel) {
        return db.insert("insert into perf_plan_group (project_id, work_type, name, script_parallel)"
                + " values (?, ?, ?, ?)", List.of(PROJECT, TYPE, name, scriptParallel));
    }

    private static void linkScene(long planId, long sceneId, String mode) {
        db.execute("insert into perf_orch_scene (plan_id, group_id, order_index, mode, wait_sec)"
                + " values (?, ?, 1, ?, 0)", List.of(planId, sceneId, mode));
    }

    private static Object run(long planId) {
        return new PerfPlanRun().handle(ctx("POST", vars(planId)));
    }

    // ---------- 五个拒绝分支 ----------

    @Test
    void unknownPlanRejected() {
        assertEquals(1004, code(run(999999)));
    }

    @Test
    void planWithoutSceneRejected() {
        long planId = createPlan();
        assertEquals(1006, code(run(planId)), "编排里还没有场景");
    }

    @Test
    void parallelScenesRejected() {
        long planId = createPlan();
        linkScene(planId, createScene("场景A", 0), "PARALLEL");
        int code = code(run(planId));
        assertEquals(1001, code, "场景间并行需多引擎并发（V2-1），未就位前显式拒绝");
    }

    @Test
    void scriptParallelSceneRejected() {
        long planId = createPlan();
        // 场景**内脚本**并行（script_parallel=1）——同样未就位
        linkScene(planId, createScene("场景B", 1), "SERIAL");
        assertEquals(1001, code(run(planId)));
    }

    // ---------- 跨项目 / 跨工作类型隔离 ----------

    @Test
    void otherProjectCannotRunThisPlan() {
        long planId = createPlan();
        linkScene(planId, createScene("场景A", 0), "SERIAL");
        ScriptContext other = ctx("POST", vars(planId));
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", 999L);   // 换一个项目
        other.project = project;
        assertEquals(1004, code(new PerfPlanRun().handle(other)),
                "plan.getIdName 带 project_id + work_type 过滤——别家项目看不見");
    }

    @Test
    void otherWorkTypeCannotRunThisPlan() {
        long planId = createPlan();
        linkScene(planId, createScene("场景A", 0), "SERIAL");
        ScriptContext other = ctx("POST", vars(planId));
        other.workType = "functional";
        assertEquals(1004, code(new PerfPlanRun().handle(other)));
    }

    // ---------- 串行编排：走到「开始执行」这层 ----------

    @Test
    void serialPlanStartsRunning() {
        long planId = createPlan();
        linkScene(planId, createScene("串行场景", 0), "SERIAL");
        Map<String, Object> out = data(run(planId));
        assertNotNull(out, "串行编排应能启动（拿到 runId 之类）");
        // 启动后编排状态应从 DRAFT 迁到 **ACTIVE**（我原猜 RUNNING，实测是 ACTIVE）
        String status = String.valueOf(db.one("select status from perf_plan where id = ?",
                List.of(planId)).get("status"));
        assertNotNull(status);
        assertEquals("ACTIVE", status, "启动后编排应置为 ACTIVE");
    }

    // ---------- 场景 → 脚本 → 单元：真正落执行 ----------

    /** 走到「场景内逐脚本登记 perf_execution」这一层——脚本行 + 压力单元都要有。 */
    @Test
    void serialPlanWithScriptCreatesExecutionAndCopiesUnits() {
        long planId = createPlan();
        long scene = createScene("串行场景", 0);
        db.execute("update perf_plan_group set engine = 'jmeter' where id = ?", List.of(scene));
        linkScene(planId, scene, "SERIAL");
        long stepId = addStep(scene, 77L, 1);
        addUnit(stepId, "单元1", 5, 10);

        Map<String, Object> out = data(run(planId));
        assertEquals(1, ((Number) out.get("executions")).intValue(), "一个脚本 → 一条执行");
        assertEquals("MANUAL", out.get("triggerType"), "无 body.triggerType → 取 plan.trigger_type");

        Map<String, Object> ex = db.one("select users, duration_sec as d, plan_run_id as r, engine"
                + " from perf_execution order by id desc limit 1", List.of());
        assertEquals(5, ((Number) ex.get("users")).intValue(), "单元用户数汇总");
        assertEquals(10, ((Number) ex.get("d")).intValue(), "单元时长取最大");
        assertEquals("jmeter", String.valueOf(ex.get("engine")), "脚本未指定引擎 → 继承场景");
        assertNotNull(ex.get("r"), "执行挂在本次 plan_run 下");
        assertEquals(1, ((Number) db.one("select count(*) as c from perf_execution_group", List.of()).get("c")).intValue(),
                "压力单元拷进执行组");
    }

    /** body 带了 triggerType 就以它为准（大写归一）。 */
    @Test
    void triggerTypeFromBodyOverridesPlan() {
        long planId = createPlan();
        linkScene(planId, createScene("串行场景", 0), "SERIAL");
        Map<String, Object> out = data(run(planId, "schedule"));
        assertEquals("SCHEDULE", out.get("triggerType"));
    }

    private static Object run(long planId, String triggerType) {
        ScriptContext context = ctx("POST", vars(planId));
        if (triggerType != null) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("triggerType", triggerType);
            context.request.body = body;
        }
        return new PerfPlanRun().handle(context);
    }

    private static long addStep(long sceneId, long scenarioId, int order) {
        return db.insert("insert into perf_plan_step (order_index, scenario_id, group_id, parallel)"
                + " values (?, ?, ?, 1)", List.of(order, scenarioId, sceneId));
    }

    private static void addUnit(long stepId, String name, int users, int durationSec) {
        db.execute("insert into perf_plan_step_group (step_id, order_index, group_name, users, duration_sec)"
                + " values (?, 1, ?, ?, ?)", List.of(stepId, name, users, durationSec));
    }
}
