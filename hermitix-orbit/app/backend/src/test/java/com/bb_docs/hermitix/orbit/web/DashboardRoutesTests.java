package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.common.ApiException;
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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 首页数据看板（{@link DashboardRoutes}）的**处理器层**用例：真 SQLite + 真内核 SQL 目录 + 真
 * {@link PluginRegistry}（用清单声明的小组件驱动）。覆盖「内核内置两维 / 插件声明并入并按 order 排序 /
 * 缺 sql 或 kind 或 SQL 报错的小组件跳过 / 清单缺 id 或缺段跳过 / 项目聚合看板（内核 + 插件，
 * 无项目上下文报错、坏组件跳过）」。
 *
 * <p>走真 {@link Router}（经 {@code register}）匹配后直调处理器，不涉网。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class DashboardRoutesTests {

    /** 测试插件声明的小组件 SQL（自成一个 SQL 源，模拟插件自带 sql 文件）。 */
    private static final String DEMO_SQL = """
            -- name: demo.rows.table
            select '甲' as name, 1 as n union all select '乙', 2
            -- name: demo.series.line
            select '2026-11-01' as x, 5 as y, 'p1' as series
            -- name: demo.stat.labelValue
            select '总用例' as label, 12 as `value`
            -- name: demo.broken.sql
            select * from no_such_table_xyz
            -- name: demo.project.count
            select '项目成员' as label, count(*) as `value` from sys_project_member where project_id = ?
            """;

    private static Database database;
    private static DataAccess db;
    private static PluginRegistry plugins;
    private static Router router;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.dashboard.resources")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        if (!SqlCatalog.keys().contains("demo.rows.table")) {
            SqlCatalog.loadText("demo", DEMO_SQL);
        }
        Path root = TestTemp.dir("dashboard-routes-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("dash.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));

        plugins = new PluginRegistry(new SystemConfigStore(database), new MenuConfigStore(database), true);
        DashboardRoutes dashboard = new DashboardRoutes(plugins, database);
        router = new Router();
        dashboard.register(router);
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        plugins.clear();
        db.execute("delete from sys_project_member");
    }

    // ── 平台看板：内核内置两维 ──────────────────────────────────────────

    @Test
    void zeroPluginsReturnsOnlyKernelWidgets() {
        List<Map<String, Object>> widgets = widgets(call("GET", "/api/v1/system/dashboard", ctx(null)));
        assertEquals(2, widgets.size(), "零插件只剩内核两维：" + keys(widgets));
        assertEquals(List.of("kernel.resources", "kernel.newUsers"), keys(widgets));
        assertEquals("stat", widgets.get(0).get("kind"));
        assertEquals("line", widgets.get(1).get("kind"));
        assertEquals("kernel", widgets.get(0).get("plugin"));

        // stat 整形为 (label, value)；内核 resources 是 union all 四行
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> data = (List<Map<String, Object>>) widgets.get(0).get("data");
        assertEquals(4, data.size(), "用户/项目/系统/项目成员四行");
        assertEquals(List.of("label", "value"), List.copyOf(data.get(0).keySet()));
    }

    // ── 平台看板：插件小组件并入 + 排序 + 整形 ──────────────────────────

    @Test
    void pluginWidgetsIncludedSortedAndShaped() {
        plugins.register(plugin("demo", List.of(
                spec("rows", "明细", "table", "demo.rows.table", 50),
                spec("series", "趋势", "line", "demo.series.line", 10)), null));

        List<Map<String, Object>> widgets = widgets(call("GET", "/api/v1/system/dashboard", ctx(null)));
        // order：resources(0) < series(10) < rows(50) < newUsers(100)
        assertEquals(List.of("kernel.resources", "series", "rows", "kernel.newUsers"), keys(widgets));

        Map<String, Object> series = widget(widgets, "series");
        assertEquals("demo", series.get("plugin"), "并入的组件带上插件 id");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> seriesData = (List<Map<String, Object>>) series.get("data");
        assertEquals(List.of("x", "y", "series"), List.copyOf(seriesData.get(0).keySet()), "三列 line 带 series");

        Map<String, Object> rows = widget(widgets, "rows");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rowsData = (List<Map<String, Object>>) rows.get("data");
        assertEquals(2, rowsData.size(), "table 行透传");
        assertEquals(List.of("name", "n"), List.copyOf(rowsData.get(0).keySet()));
    }

    @Test
    void sortsByOrderAsStringAndFallsBackToZeroOnNonNumber() {
        plugins.register(plugin("demo", List.of(
                spec("fivenum", "字符串序", "stat", "demo.stat.labelValue", 0, "5"),
                spec("nan", "非数字序", "stat", "demo.stat.labelValue", 0, "not-a-number")), null));

        // "5" 解析为 5，"not-a-number" 回落 0（并吞掉 NumberFormatException）
        List<String> ordered = keys(widgets(call("GET", "/api/v1/system/dashboard", ctx(null))));
        assertTrue(ordered.indexOf("nan") < ordered.indexOf("fivenum"),
                "非数字序回落 0，应排在 5 之前：" + ordered);
    }

    @Test
    void skipsSpecsWithoutSqlOrKindAndOnSqlFailure() {
        Map<String, Object> noSql = spec("nosql", "缺 sql", "stat", null, 0);
        Map<String, Object> noKind = spec("nokind", "缺 kind", null, "demo.stat.labelValue", 0);
        Map<String, Object> broken = spec("bad", "坏 sql", "stat", "demo.broken.sql", 0);
        plugins.register(plugin("demo", List.of(noSql, noKind, broken), null));

        // 三个都不产出组件；只剩内核两维
        assertEquals(List.of("kernel.resources", "kernel.newUsers"),
                keys(widgets(call("GET", "/api/v1/system/dashboard", ctx(null)))),
                "缺 sql / 缺 kind / SQL 报错 一律跳过该组件");
    }

    @Test
    void skipsPluginWithoutIdOrWithoutDashboardSection() {
        // 清单在（active() 认它）但 id 为空 → 跳过；另一插件 id 有但 dashboard 段为 null → 跳过
        PluginLoader.LoadedPlugin noId = plugin(null, List.of(spec("x", "t", "stat", "demo.stat.labelValue", 0)), null);
        PluginLoader.LoadedPlugin noSection = plugin("empty", null, null);
        plugins.register(noId);
        plugins.register(noSection);

        assertEquals(List.of("kernel.resources", "kernel.newUsers"),
                keys(widgets(call("GET", "/api/v1/system/dashboard", ctx(null)))),
                "缺 id / 缺 dashboard 段 的插件不产出组件");
    }

    // ── 项目聚合看板 ────────────────────────────────────────────────────

    @Test
    void projectOverviewRequiresProjectContext() {
        ApiException ex = assertThrows(ApiException.class,
                () -> call("GET", "/api/v1/projects/pay/overview", ctx(null)));
        assertEquals(1006, ex.getCode(), "无当前项目应显式报错");
    }

    @Test
    void projectOverviewAggregatesKernelAndPluginWidgets() {
        long projectId = 42L;
        db.execute("insert into sys_project_member (project_id, user_id, create_time) values (?, 1, '2026-11-05')",
                List.of(projectId));
        db.execute("insert into sys_project_member (project_id, user_id, create_time) values (?, 2, '2026-11-05')",
                List.of(projectId));
        plugins.register(plugin("demo", null, List.of(spec("members", "项目人数", "stat", "demo.project.count", 0))));

        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) env(
                call("GET", "/api/v1/projects/pay/overview", ctx(projectId))).get("data");
        assertEquals(projectId, ((Number) data.get("projectId")).longValue());

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> widgets = (List<Map<String, Object>>) data.get("widgets");
        assertEquals(List.of("kernel.project.members", "members"), keys(widgets));

        // 内核组件按 project_id 过滤：本项目 2 人
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> kernelData =
                (List<Map<String, Object>>) widget(widgets, "kernel.project.members").get("data");
        assertEquals(2, ((Number) kernelData.get(0).get("value")).intValue());
    }

    @Test
    void projectOverviewSkipsBrokenPluginWidget() {
        long projectId = 7L;
        plugins.register(plugin("demo", null, List.of(
                spec("bad", "坏 sql", "stat", "demo.broken.sql", 0),
                spec("unknown", "未知 key", "stat", "demo.no.such.key", 0))));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> widgets =
                (List<Map<String, Object>>) ((Map<String, Object>) env(
                        call("GET", "/api/v1/projects/pay/overview", ctx(projectId))).get("data")).get("widgets");
        assertEquals(List.of("kernel.project.members"), keys(widgets), "坏/未知组件跳过，只剩内核示例");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static PluginLoader.LoadedPlugin plugin(String id, List<Map<String, Object>> dashboard,
                                                    List<Map<String, Object>> projectDashboard) {
        PluginManifest manifest = new PluginManifest();
        manifest.id = id;
        manifest.dashboard = dashboard == null ? null : new ArrayList<>(dashboard);
        manifest.projectDashboard = projectDashboard == null ? null : new ArrayList<>(projectDashboard);
        PluginLoader.LoadedPlugin loaded = new PluginLoader.LoadedPlugin();
        loaded.manifest = manifest;
        return loaded;
    }

    /** 造一个组件声明；{@code sql}=null 表示缺 sql 段。 */
    private static Map<String, Object> spec(String key, String title, String kind, String sql, long order) {
        return spec(key, title, kind, sql, order, order);
    }

    private static Map<String, Object> spec(String key, String title, String kind, String sql, long order,
                                            Object rawOrder) {
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("key", key);
        spec.put("title", title);
        if (kind != null) {
            spec.put("kind", kind);
        }
        if (sql != null) {
            spec.put("sql", sql);
        }
        spec.put("order", rawOrder);
        return spec;
    }

    private static ScriptContext ctx(Long projectId) {
        ScriptContext context = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        request.pathVars = new LinkedHashMap<>();
        context.request = request;
        if (projectId != null) {
            Map<String, Object> project = new LinkedHashMap<>();
            project.put("id", projectId);
            context.project = project;
        }
        return context;
    }

    @SuppressWarnings("unchecked")
    private static Object call(String method, String path, ScriptContext ctx) {
        Map<String, Object> matched = router.match(method, path);
        assertTrue(matched != null, "路由未命中：" + method + " " + path);
        ctx.request.pathVars.putAll((Map<String, String>) matched.get("pathVars"));
        return ((ApiHandler) matched.get("handler")).handle(ctx);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> env(Object raw) {
        return (Map<String, Object>) raw;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> widgets(Object envelope) {
        return (List<Map<String, Object>>) env(envelope).get("data");
    }

    private static List<String> keys(List<Map<String, Object>> widgets) {
        List<String> keys = new ArrayList<>();
        for (Map<String, Object> widget : widgets) {
            keys.add(String.valueOf(widget.get("key")));
        }
        return keys;
    }

    private static Map<String, Object> widget(List<Map<String, Object>> widgets, String key) {
        for (Map<String, Object> widget : widgets) {
            if (key.equals(widget.get("key"))) {
                return widget;
            }
        }
        throw new AssertionError("没有 key=" + key + " 的组件：" + keys(widgets));
    }
}
