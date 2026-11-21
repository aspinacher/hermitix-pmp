package com.bb_docs.hermitix.orbit.perf;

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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 脚本调试 / 静态检查 {@link DebugScript}：真 SQLite + 真 SQL，直调 handler（不启动压测）。
 *
 * <p>钉的是「**静态诊断给得对、给得全**」：先能解析，再数线程组；没有脚本 / 解析失败 / 无线程组
 * 都要**当场说清**（`ok=false` + `error` 级诊断），不能默默放行；用到参数化文件却没上传、用到
 * JSR223/BeanShell 却没扩展包、多线程组只勾了一部分——按 `warn`/`info` 提示（**不置 ok=false**，
 * 那些只是提醒）。线程组没名字回落到「线程组 N」。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class DebugScriptTests {

    private static final long PROJECT = 7L;
    private static final String TYPE = "performance";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.scenarioFile.countByKind")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("debug-script-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("debug.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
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
    void clean() {
        for (String table : List.of("perf_scenario_script_draft", "perf_thread_group", "perf_scenario_file",
                "perf_scenario")) {
            db.execute("delete from " + table);
        }
    }

    @Test
    void noScriptReturnsErrorDiagnostic() {
        long scenarioId = seedScenario(PROJECT);

        Map<String, Object> result = inspect(scenarioId);

        assertEquals(Boolean.FALSE, result.get("ok"), "没有脚本就不算通过");
        assertEquals("error", firstLevel(result));
        assertTrue(firstMessage(result).contains("还没有脚本"), "要说清为什么：" + firstMessage(result));
    }

    @Test
    void reportsParsedThreadGroups() {
        long scenarioId = seedScenario(PROJECT);
        saveDraft(scenarioId, "plan.jmx",
                plan("<ThreadGroup testname=\"登录\"/><ThreadGroup testname=\"查询\"/>"));

        Map<String, Object> result = inspect(scenarioId);

        assertEquals(Boolean.TRUE, result.get("ok"));
        assertEquals("plan.jmx", result.get("source"));
        assertEquals(2, ((Number) result.get("threadGroups")).intValue(), "数出两个线程组");
        assertTrue(levels(result).contains("ok"));
        assertTrue(firstMessage(result).contains("登录") && firstMessage(result).contains("查询"),
                "诊断里要报出组名：" + firstMessage(result));
    }

    @Test
    void blankThreadGroupNameFallsBackToIndex() {
        long scenarioId = seedScenario(PROJECT);
        saveDraft(scenarioId, "plan.jmx", plan("<ThreadGroup testname=\"  \"/><ThreadGroup/>"));

        Map<String, Object> result = inspect(scenarioId);

        assertEquals(Boolean.TRUE, result.get("ok"));
        assertEquals(2, ((Number) result.get("threadGroups")).intValue());
        assertTrue(firstMessage(result).contains("线程组 1") && firstMessage(result).contains("线程组 2"),
                "没名字回落「线程组 N」：" + firstMessage(result));
    }

    @Test
    void unparseableXmlReturnsErrorDiagnostic() {
        long scenarioId = seedScenario(PROJECT);
        saveDraft(scenarioId, "broken.jmx", "<jmeterTestPlan><hashTree>");

        Map<String, Object> result = inspect(scenarioId);

        assertEquals(Boolean.FALSE, result.get("ok"));
        assertEquals("error", firstLevel(result));
        assertTrue(firstMessage(result).contains("XML 解析失败"), "要指出解析失败：" + firstMessage(result));
        assertEquals("broken.jmx", result.get("source"));
    }

    @Test
    void noThreadGroupIsAnError() {
        long scenarioId = seedScenario(PROJECT);
        saveDraft(scenarioId, "empty.jmx", plan(""));

        Map<String, Object> result = inspect(scenarioId);

        assertEquals(Boolean.FALSE, result.get("ok"), "没有线程组无法压测 → 不通过");
        assertTrue(firstMessage(result).contains("没有找到任何线程组"), firstMessage(result));
    }

    @Test
    void csvDataSetWithoutParamFileWarnsButStaysOk() {
        long scenarioId = seedScenario(PROJECT);
        saveDraft(scenarioId, "plan.jmx",
                plan("<ThreadGroup testname=\"g\"/><CSVDataSet filename=\"users.csv\"/>"));

        Map<String, Object> result = inspect(scenarioId);

        assertEquals(Boolean.TRUE, result.get("ok"), "只是提醒，不算失败");
        assertTrue(levels(result).contains("warn"), "warn 级诊断要在：" + levels(result));
        assertTrue(messages(result).contains("参数化文件"), messages(result));
    }

    @Test
    void csvDataSetWithParamFileDoesNotWarn() {
        long scenarioId = seedScenario(PROJECT);
        insertFile(scenarioId, "DATA", "users.csv");
        saveDraft(scenarioId, "plan.jmx",
                plan("<ThreadGroup testname=\"g\"/><CSVDataSet filename=\"users.csv\"/>"));

        assertFalse(levels(inspect(scenarioId)).contains("warn"), "传了参数化文件就不该再提醒");
    }

    @Test
    void jsr223WithoutExtensionJarInforms() {
        long scenarioId = seedScenario(PROJECT);
        saveDraft(scenarioId, "plan.jmx", plan("<ThreadGroup testname=\"g\"/><JSR223Sampler/>"));

        Map<String, Object> result = inspect(scenarioId);

        assertEquals(Boolean.TRUE, result.get("ok"));
        assertTrue(levels(result).contains("info"));
        assertTrue(messages(result).contains("JSR223"), messages(result));

        // 传了扩展包 → 不再 info
        long withJar = seedScenario(PROJECT);
        insertFile(withJar, "JAR", "lib.jar");
        saveDraft(withJar, "plan.jmx", plan("<ThreadGroup testname=\"g\"/><JSR223Sampler/>"));
        assertFalse(messages(inspect(withJar)).contains("JSR223"));
    }

    @Test
    void partiallySelectedThreadGroupsInform() {
        long scenarioId = seedScenario(PROJECT);
        saveDraft(scenarioId, "plan.jmx",
                plan("<ThreadGroup testname=\"a\"/><ThreadGroup testname=\"b\"/>"));
        insertThreadGroup(scenarioId, "a", 1);
        insertThreadGroup(scenarioId, "b", 0);

        assertTrue(messages(inspect(scenarioId)).contains("只勾选"), "多线程组只勾一部分要提示");

        // 全选 / 全不选都不该提示
        long allSelected = seedScenario(PROJECT);
        saveDraft(allSelected, "plan.jmx",
                plan("<ThreadGroup testname=\"a\"/><ThreadGroup testname=\"b\"/>"));
        insertThreadGroup(allSelected, "a", 1);
        insertThreadGroup(allSelected, "b", 1);
        assertFalse(messages(inspect(allSelected)).contains("只勾选"));

        long noneSelected = seedScenario(PROJECT);
        saveDraft(noneSelected, "plan.jmx",
                plan("<ThreadGroup testname=\"a\"/><ThreadGroup testname=\"b\"/>"));
        insertThreadGroup(noneSelected, "a", 0);
        assertFalse(messages(inspect(noneSelected)).contains("只勾选"), "一个都没勾就不提「勾了一部分」");
    }

    @Test
    void requiresProjectAndWorkTypeContext() {
        long scenarioId = seedScenario(PROJECT);
        assertThrows(ApiException.class, () -> new DebugScript().handle(ctx(scenarioId, null, TYPE)), "缺项目");
        assertThrows(ApiException.class, () -> new DebugScript().handle(ctx(scenarioId, PROJECT, null)), "缺工作类型");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Map<String, Object> inspect(long scenarioId) {
        return data(new DebugScript().handle(ctx(scenarioId, PROJECT, TYPE)));
    }

    private static ScriptContext ctx(long scenarioId, Long projectId, String workType) {
        ScriptContext ctx = new ScriptContext(db);
        if (projectId != null) {
            Map<String, Object> project = new LinkedHashMap<>();
            project.put("id", projectId);
            ctx.project = project;
        }
        ctx.workType = workType;
        ctx.user = Map.of("username", "alice");
        ServerRequest request = new ServerRequest();
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("id", String.valueOf(scenarioId));
        request.pathVars = vars;
        ctx.request = request;
        return ctx;
    }

    private static String plan(String body) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><jmeterTestPlan><hashTree>" + body
                + "</hashTree></jmeterTestPlan>";
    }

    private static long seedScenario(long projectId) {
        return db.insert("insert into perf_scenario (project_id, work_type, name, is_deleted) values (?, ?, ?, 0)",
                List.of(projectId, TYPE, "冒烟-" + System.nanoTime()));
    }

    private static void saveDraft(long scenarioId, String filename, String content) {
        db.execute("insert into perf_scenario_script_draft (scenario_id, filename, content, update_time)"
                + " values (?, ?, ?, '2026-11-05')", List.of(scenarioId, filename, content));
    }

    private static void insertFile(long scenarioId, String kind, String filename) {
        db.execute("insert into perf_scenario_file (project_id, work_type, scenario_id, kind, filename,"
                + " stored_path, create_time) values (?, ?, ?, ?, ?, ?, '2026-11-05')",
                List.of(PROJECT, TYPE, scenarioId, kind, filename, "store/" + filename));
    }

    private static void insertThreadGroup(long scenarioId, String name, int selected) {
        db.execute("insert into perf_thread_group (scenario_id, name, selected, order_index)"
                + " values (?, ?, ?, 0)", List.of(scenarioId, name, selected));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> diagnostics(Map<String, Object> result) {
        return (List<Map<String, Object>>) result.get("diagnostics");
    }

    private static List<String> levels(Map<String, Object> result) {
        List<String> levels = new ArrayList<>();
        for (Map<String, Object> item : diagnostics(result)) {
            levels.add(String.valueOf(item.get("level")));
        }
        return levels;
    }

    private static String messages(Map<String, Object> result) {
        StringBuilder builder = new StringBuilder();
        for (Map<String, Object> item : diagnostics(result)) {
            builder.append(item.get("message")).append(' ');
        }
        return builder.toString();
    }

    private static String firstLevel(Map<String, Object> result) {
        return String.valueOf(diagnostics(result).get(0).get("level"));
    }

    private static String firstMessage(Map<String, Object> result) {
        return String.valueOf(diagnostics(result).get(0).get("message"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }
}
