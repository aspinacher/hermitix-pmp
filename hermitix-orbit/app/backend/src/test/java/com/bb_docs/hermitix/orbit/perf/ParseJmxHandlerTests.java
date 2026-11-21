package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.LocalFileStore;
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
 * 解析脚本线程组（{@link ParseJmx}）的**处理器层**用例：真 SQLite（内核 `sys_config` + 性能表）
 * + 真 SQL 目录 + 真 {@link LocalFileStore}。
 *
 * <p>钉住：没脚本 1004 / 脚本坏或没线程组 1006、**重复解析保留原有勾选**（按线程组名匹配）、
 * 无名线程组回落「线程组 N」，以及**加载即自动格式化监听器**（白名单外移除、缺查看结果树则补一个，
 * 并据此存一版新脚本）。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class ParseJmxHandlerTests {

    private static final long PROJECT = 2L;
    private static final String TYPE = "performance";
    private static final long SCENARIO = 61L;

    private static final String TWO_GROUPS_WITH_TREE = """
            <?xml version="1.0" encoding="UTF-8"?>
            <jmeterTestPlan version="1.2">
              <hashTree>
                <TestPlan testname="冒烟压测"/>
                <hashTree>
                  <ThreadGroup testname="标准组">
                    <stringProp name="ThreadGroup.num_threads">20</stringProp>
                  </ThreadGroup>
                  <hashTree/>
                  <ThreadGroup testname="组长">
                    <stringProp name="ThreadGroup.num_threads">10</stringProp>
                  </ThreadGroup>
                  <hashTree/>
                  <ResultCollector guiclass="ViewResultsFullVisualizer" testclass="ResultCollector" testname="查看结果树"/>
                  <hashTree/>
                </hashTree>
              </hashTree>
            </jmeterTestPlan>
            """;

    private static final String NO_GROUP = """
            <?xml version="1.0" encoding="UTF-8"?>
            <jmeterTestPlan version="1.2">
              <hashTree>
                <TestPlan testname="T"/>
                <hashTree>
                  <ResultCollector guiclass="ViewResultsFullVisualizer" testclass="ResultCollector" testname="查看结果树"/>
                  <hashTree/>
                </hashTree>
              </hashTree>
            </jmeterTestPlan>
            """;

    private static final String UNNAMED_GROUP = """
            <?xml version="1.0" encoding="UTF-8"?>
            <jmeterTestPlan version="1.2">
              <hashTree>
                <TestPlan testname="T"/>
                <hashTree>
                  <ThreadGroup>
                    <stringProp name="ThreadGroup.num_threads">3</stringProp>
                  </ThreadGroup>
                  <hashTree/>
                  <ResultCollector guiclass="ViewResultsFullVisualizer" testclass="ResultCollector" testname="查看结果树"/>
                  <hashTree/>
                </hashTree>
              </hashTree>
            </jmeterTestPlan>
            """;

    private static final String EXTRA_LISTENER = """
            <?xml version="1.0" encoding="UTF-8"?>
            <jmeterTestPlan version="1.2">
              <hashTree>
                <TestPlan testname="T"/>
                <hashTree>
                  <ThreadGroup testname="标准组">
                    <stringProp name="ThreadGroup.num_threads">20</stringProp>
                  </ThreadGroup>
                  <hashTree/>
                  <ResultCollector guiclass="SummaryReport" testclass="ResultCollector" testname="汇总报告"/>
                  <hashTree/>
                </hashTree>
              </hashTree>
            </jmeterTestPlan>
            """;

    private static Database database;
    private static DataAccess db;
    private static LocalFileStore files;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.threadGroup.nameSelected")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("parse-jmx-handler-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("parse.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        files = new LocalFileStore(root.resolve("uploads").toString());
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        for (String table : List.of("perf_thread_group", "perf_scenario_script_draft", "perf_script_version",
                "perf_scenario_active_script", "perf_scenario_file")) {
            db.execute("delete from " + table);
        }
        db.execute("delete from sys_config");
    }

    @Test
    void missingScriptRejected() {
        assertEquals(1004, code(run()), "没有脚本 → 1004");
    }

    @Test
    void unparsableScriptRejected() {
        draft("this is not xml at all");
        assertEquals(1006, code(run()), "脚本坏 → 1006（格式化失败不挡住解析，由解析兜底）");
    }

    @Test
    void noThreadGroupRejected() {
        draft(NO_GROUP);
        assertEquals(1006, code(run()), "没找到线程组 → 1006");
    }

    @Test
    void preservesExistingSelectionByName() {
        draft(TWO_GROUPS_WITH_TREE);
        db.execute("insert into perf_thread_group (scenario_id, name, selected, order_index) values (?, ?, 0, 0)",
                List.of(SCENARIO, "标准组"));

        List<Map<String, Object>> groups = groups(data(run()));
        assertEquals(2, groups.size());
        assertEquals(0, ((Number) byName(groups, "标准组").get("selected")).intValue(),
                "同名线程组沿用之前的勾选（取消勾选不被重置）");
        assertEquals(1, ((Number) byName(groups, "组长").get("selected")).intValue(), "新线程组默认勾选");
    }

    @Test
    void unnamedThreadGroupGetsFallbackName() {
        draft(UNNAMED_GROUP);
        List<Map<String, Object>> groups = groups(data(run()));
        assertEquals("线程组 1", groups.get(0).get("name"), "无名线程组按序号回落");
    }

    @Test
    void normalizesListenersOnLoad() {
        draft(EXTRA_LISTENER);

        Map<String, Object> data = data(run());
        assertEquals(List.of("汇总报告"), data.get("removedListeners"), "白名单外的监听器被移除");
        assertEquals(Boolean.TRUE, data.get("addedViewResultsTree"), "缺查看结果树则补一个");
        assertEquals(1, groups(data).size(), "线程组照常解析");
        assertEquals(1, count("select count(*) as c from perf_script_version"),
                "改动了 → 存一版新脚本（之后都基于这一版）");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static void draft(String content) {
        db.execute("insert into perf_scenario_script_draft (scenario_id, filename, content, update_time)"
                + " values (?, 's.jmx', ?, '2026-01-01 00:00:00')", List.of(SCENARIO, content));
    }

    private static Object run() {
        ScriptContext ctx = new ScriptContext(db, files);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("id", String.valueOf(SCENARIO));
        ctx.request = request;
        return new ParseJmx().handle(ctx);
    }

    private static int count(String sql) {
        return ((Number) db.one(sql).get("c")).intValue();
    }

    private static Map<String, Object> byName(List<Map<String, Object>> groups, String name) {
        return groups.stream().filter(g -> name.equals(g.get("name"))).findFirst().orElseThrow();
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
    private static List<Map<String, Object>> groups(Map<String, Object> data) {
        return (List<Map<String, Object>>) data.get("groups");
    }
}
