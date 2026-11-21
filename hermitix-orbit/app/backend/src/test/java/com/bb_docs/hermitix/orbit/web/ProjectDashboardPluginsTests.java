package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.MenuConfigStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import com.bb_docs.hermitix.orbit.plugin.PluginLoader;
import com.bb_docs.hermitix.orbit.plugin.PluginManifest;
import com.bb_docs.hermitix.orbit.plugin.PluginRegistry;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 项目看板 **各插件贡献段**（S-143 P3）：拿**真** `module.json` + **真** 插件 SQL + 真 SQLite，
 * 走 `GET /projects/{slug}/overview` 直调处理器。
 *
 * <p>钉的是「**声明与 SQL 真的对得上、且真按项目过滤**」：机制层由 {@link DashboardRoutesTests} 验，
 * 这里验的是**产物**——三个项目级插件（功能用例 / 缺陷 / 性能）各自的一段能不能取到数、
 * 换一个项目数会不会跟着变（不串项目），以及**没有一段被静默丢掉**（key 写错 / 表名写错都会
 * 被 `resolveProject` 吞成 warn 而不报错，只靠组件数才能发现）。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class ProjectDashboardPluginsTests {

    /** 本用例覆盖的项目级插件（清单 + SQL 都是仓库里的那一份）。 */
    private static final List<String> PLUGINS = List.of("delivery", "spec-performance");

    /** 每个插件 SQL 文件里的一个代表键：别的测试已装载过就复用，避免同源重复装载。 */
    private static final Map<String, String> PROBE_KEYS = Map.of(
            "delivery", "testcase.projectDashboard.casesByType",
            "defect", "defect.projectDashboard.byStatus",
            "spec-performance", "spec-performance.projectDashboard.execByStatus");

    private static final long PROJECT_A = 1L;
    private static final long PROJECT_B = 2L;

    private static Database database;
    private static DataAccess db;
    private static PluginRegistry plugins;
    private static Router router;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        if (!SqlCatalog.keys().contains("defect.projectDashboard.byStatus")) {
            SqlCatalog.loadText("defect", Files.readString(
                    Path.of("app/modules/delivery/sql/defect/defect.sql"), StandardCharsets.UTF_8));
        }
        for (String plugin : PLUGINS) {
            if (!SqlCatalog.keys().contains(PROBE_KEYS.get(plugin))) {
                // M2-3 聚合：delivery 的域 SQL 在 sql/<域>/ 子目录，key 前缀保留原插件 id
                String sqlPrefix = plugin.equals("delivery") ? "testcase" : plugin;
                String sqlPath = plugin.equals("delivery")
                        ? "app/modules/delivery/sql/testcase/testcase.sql"
                        : "app/modules/" + plugin + "/sql/" + plugin + ".sql";
                SqlCatalog.loadText(sqlPrefix, Files.readString(Path.of(sqlPath), StandardCharsets.UTF_8));
            }
        }

        Path root = TestTemp.dir("project-dashboard-plugins-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("pd.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        for (String plugin : PLUGINS) {
            database.runScript(Files.readString(
                    Path.of(plugin.equals("delivery")
                            ? "app/modules/delivery/db/migration/V204__testcase_init.sql"
                            : "app/modules/" + plugin + "/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        }
        database.runScript(Files.readString(
                Path.of("app/modules/delivery/db/migration/V207__defect_init.sql"), StandardCharsets.UTF_8));

        plugins = new PluginRegistry(new SystemConfigStore(database), new MenuConfigStore(database), true);
        ObjectMapper json = new ObjectMapper();
        for (String plugin : PLUGINS) {
            PluginManifest manifest = json.readValue(
                    Path.of("app/modules/" + plugin + "/module.json").toFile(), PluginManifest.class);
            PluginLoader.LoadedPlugin loaded = new PluginLoader.LoadedPlugin();
            loaded.manifest = manifest;
            // M2-3 聚合后 delivery requires executor/plan——本用例只验小组件 SQL 解析，依赖图不在范围内
            manifest.requires = null;
            plugins.register(loaded);
        }

        router = new Router();
        new DashboardRoutes(plugins, database).register(router);
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        for (String table : List.of("test_case", "defect", "perf_scenario", "perf_execution")) {
            db.execute("delete from " + table);
        }
    }

    @Test
    void everyDeclaredWidgetResolves() {
        // 一段都没有「有声明、取不到数」的情况——key / 表名 / 列名任一处写错都会静默少一张卡
        List<String> keys = keys(widgets(PROJECT_A));

        assertTrue(keys.containsAll(List.of("testcase.projectCasesByType", "defect.projectByStatus",
                "perf.projectScenarioCount", "perf.projectExecByStatus")), "三个插件的四段都应在：" + keys);
    }

    @Test
    void eachWidgetAggregatesOnlyItsOwnProject() {
        seedProjectA();
        seedProjectB();

        List<Map<String, Object>> a = widgets(PROJECT_A);
        List<Map<String, Object>> b = widgets(PROJECT_B);

        // A：2 接口 + 1 UI；B：1 接口（B 的行不得进 A）
        assertEquals(List.of(Row.of("API_TEST", 2), Row.of("UI_TEST", 1)), rowsOf(a, "testcase.projectCasesByType"));
        assertEquals(List.of(Row.of("API_TEST", 1)), rowsOf(b, "testcase.projectCasesByType"));

        // 缺陷按状态：A 有 NEW×2 + CLOSED×1
        assertEquals(List.of(Row.of("NEW", 2), Row.of("CLOSED", 1)), rowsOf(a, "defect.projectByStatus"));

        // 性能：场景数 + 执行状态分布（各状态给不同条数，避免同值排序不定）
        assertEquals(List.of(Row.of("性能场景", 2)), rowsOf(a, "perf.projectScenarioCount"));
        assertEquals(List.of(Row.of("已完成", 3), Row.of("失败", 1)), rowsOf(a, "perf.projectExecByStatus"));
        assertEquals(List.of(Row.of("性能场景", 1)), rowsOf(b, "perf.projectScenarioCount"));
    }

    @Test
    void emptyProjectYieldsZeroRowsNotBrokenWidgets() {
        // 一条数据都没有的项目：组件仍在（SQL 合法），只是数据为空——不该整段消失
        List<Map<String, Object>> a = widgets(PROJECT_A);

        assertTrue(rowsOf(a, "testcase.projectCasesByType").isEmpty(), "没有用例 → 空数据");
        assertTrue(rowsOf(a, "defect.projectByStatus").isEmpty());
        assertEquals(List.of(Row.of("性能场景", 0)), rowsOf(a, "perf.projectScenarioCount"), "count 恒有一行 0");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private void seedProjectA() {
        insertCase(PROJECT_A, "登录", "API_TEST");
        insertCase(PROJECT_A, "下单", "API_TEST");
        insertCase(PROJECT_A, "首页渲染", "UI_TEST");
        insertDefect(PROJECT_A, "崩了", "NEW");
        insertDefect(PROJECT_A, "又崩了", "NEW");
        insertDefect(PROJECT_A, "已修", "CLOSED");
        insertScenario(PROJECT_A, "冒烟");
        insertScenario(PROJECT_A, "压测");
        insertExecution(PROJECT_A, "DONE");
        insertExecution(PROJECT_A, "DONE");
        insertExecution(PROJECT_A, "DONE");
        insertExecution(PROJECT_A, "FAILED");
    }

    private void seedProjectB() {
        insertCase(PROJECT_B, "B 的用例", "API_TEST");
        insertScenario(PROJECT_B, "B 的场景");
    }

    private static void insertCase(long projectId, String name, String caseType) {
        db.execute("insert into test_case (project_id, work_type, name, case_type, is_deleted)"
                + " values (?, 'functional', ?, ?, 0)", List.of(projectId, name, caseType));
    }

    private static void insertDefect(long projectId, String title, String status) {
        db.execute("insert into defect (project_id, work_type, title, status, is_deleted)"
                + " values (?, 'functional', ?, ?, 0)", List.of(projectId, title, status));
    }

    private static void insertScenario(long projectId, String name) {
        db.execute("insert into perf_scenario (project_id, work_type, name, is_deleted)"
                + " values (?, 'performance', ?, 0)", List.of(projectId, name));
    }

    private static void insertExecution(long projectId, String status) {
        db.execute("insert into perf_execution (project_id, work_type, scenario_id, status, create_time)"
                + " values (?, 'performance', 1, ?, '2026-11-06 10:00:00')", List.of(projectId, status));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> widgets(long projectId) {
        ScriptContext context = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        request.pathVars = new LinkedHashMap<>();
        context.request = request;
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", projectId);
        context.project = project;

        Map<String, Object> matched = router.match("GET", "/api/v1/projects/pay/overview");
        context.request.pathVars.putAll((Map<String, String>) matched.get("pathVars"));
        Map<String, Object> envelope = (Map<String, Object>) ((ApiHandler) matched.get("handler")).handle(context);

        return (List<Map<String, Object>>) ((Map<String, Object>) envelope.get("data")).get("widgets");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> dataOf(List<Map<String, Object>> widgets, String key) {
        for (Map<String, Object> widget : widgets) {
            if (key.equals(widget.get("key"))) {
                return (List<Map<String, Object>>) widget.get("data");
            }
        }
        throw new AssertionError("没有 key=" + key + " 的组件：" + keys(widgets));
    }

    /** 把 `(label, value)` 整形结果转成可比对的「标签=值」列表（value 归一到 int，躲开 Integer/Long 差异）。 */
    private static List<Row> rowsOf(List<Map<String, Object>> widgets, String key) {
        List<Row> rows = new ArrayList<>();
        for (Map<String, Object> row : dataOf(widgets, key)) {
            rows.add(Row.of(String.valueOf(row.get("label")), ((Number) row.get("value")).intValue()));
        }
        return rows;
    }

    private static List<String> keys(List<Map<String, Object>> widgets) {
        List<String> keys = new ArrayList<>();
        for (Map<String, Object> widget : widgets) {
            keys.add(String.valueOf(widget.get("key")));
        }
        return keys;
    }

    private record Row(String label, int value) {
        static Row of(String label, int value) {
            return new Row(label, value);
        }
    }
}
