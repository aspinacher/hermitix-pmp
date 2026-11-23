package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.MenuConfigStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link PluginRegistry} 未覆盖分支的**第二十三批补测**（coverage-gap 逐行钉）：
 * 全局开关关死 / 启停快照对无关键的跳过 / {@code dependentsOf}（卸载拦截的名单，含排序）/
 * {@code menus} 与 {@code frontends} 两条视图委托 / 钩子·事件·定时任务对
 * 「没订阅就跳过」的三处 {@code continue} / {@code classpathDepsOf} 的 requires ∪ imports 合并。
 *
 * <p>夹具与 {@code PluginRuntimeTests} 同形：真 H2 + 内核 baseline（启停状态落在
 * {@code sys_config}，菜单覆盖落在 {@code sys_menu_config}）——但**不跑插件运行时**：
 * {@link PluginLoader.LoadedPlugin} 是纯数据壳（清单 + 目录 + 类加载器），直接在内存里造，
 * 注册表的行为只取决于清单内容，不需要真包。</p>
 *
 * <p><b>如实留白（修后仍不可达）</b>：{@code childrenOf}（L386-387）是插件菜单拆到
 * {@code PluginMenus}（S-232）后的**遗留死码**——本类内已无任何调用方，按 03 册
 * 「不为不可达代码编测试」留白，随 D3 excludes（或届时顺手删掉）。</p>
 *
 * @author aspinacher
 * @since 2026-11-23
 */
class PluginRegistryCoverageTests {

    private static Database database;
    private static SystemConfigStore configStore;
    private static MenuConfigStore menuStore;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText(SqlCatalog.KERNEL_SOURCE, Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("plugin-registry-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("registry.db").toString()
                .replace(java.io.File.separatorChar, '/')
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        configStore = new SystemConfigStore(database);
        menuStore = new MenuConfigStore(database);
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    /** 启停与菜单覆盖都落库——不清理会悄悄影响后面的用例。 */
    @BeforeEach
    void clean() {
        database.execute("delete from sys_config");
        database.execute("delete from sys_menu_config");
    }

    // ── 启停判定 ────────────────────────────────────────────────────────

    /** 全局开关关死 ⇒ 一个插件都不算启用（「零插件形态」的验证入口）。 */
    @Test
    void globalSwitchOffDisablesEverything() {
        PluginRegistry registry = new PluginRegistry(configStore, menuStore, false);
        registry.register(plugin("demo"));

        assertFalse(registry.isEnabled("demo"), "全局开关关 ⇒ 一律未启用");
        assertTrue(registry.active().isEmpty(), "生效清单为空");
        assertTrue(registry.menus().isEmpty(), "菜单也不下发");
    }

    /** 启停快照只认 plugin.&lt;id&gt;.enabled 形状的键——形状不符的跳过（continue），其余照常判定。 */
    @Test
    void enabledStateSnapshotIgnoresUnrelatedKeys() {
        // 三种「形状不符」都要有：完全无关键（前缀就不对）、有 plugin. 前缀但后缀不对——
        // 字节码把 continue 折进最后一个条件的跳转里，两种形态都要走到才算覆盖。
        configStore.put("layout.default", "pc");               // 前缀不符 → 跳过
        configStore.put("plugin.demo.desc", "演示插件");        // 有前缀、后缀不符 → 跳过
        configStore.put("plugin.demo.enabled", "false");       // 匹配键：值 false
        PluginRegistry registry = new PluginRegistry(configStore, menuStore, true);

        assertFalse(registry.isEnabled("demo"), "配置了 false 的插件未启用");
        assertTrue(registry.isEnabled("other"), "没配的插件缺省启用");
    }

    /** 管理员启停：写入 sys_config 且缓存立即失效（禁用后 isEnabled 马上翻面）。 */
    @Test
    void setEnabledPersistsAndFlipsImmediately() {
        PluginRegistry registry = new PluginRegistry(configStore, menuStore, true);
        registry.register(plugin("demo"));
        assertTrue(registry.isEnabled("demo"), "缺省启用");

        registry.setEnabled("demo", false);

        assertFalse(registry.isEnabled("demo"), "禁用立即生效（缓存已失效）");
        assertEquals("false", configStore.get("plugin.demo.enabled"), "状态已持久化（重启后仍在）");
    }

    // ── dependentsOf（卸载前的拦截名单） ────────────────────────────────

    /**
     * 依赖名单：只列**生效中**且依赖指定插件的插件，按 id 自然排序。
     * 登记顺序故意倒着（zeta 先于 alpha），排序后才对得上。
     */
    @Test
    void dependentsOfListsSortedEnabledDependents() {
        PluginRegistry registry = new PluginRegistry(configStore, menuStore, true);
        registry.register(pluginWithRequires("zeta", "beta"));
        registry.register(pluginWithRequires("alpha", "beta"));
        registry.register(plugin("beta"));

        assertEquals(List.of("alpha", "zeta"), registry.dependentsOf("beta"),
                "两个依赖方都在名单里，且按 id 排序（与登记顺序无关）");
        assertTrue(registry.dependentsOf("alpha").isEmpty(), "没人依赖 alpha → 空名单");
    }

    /** 被禁用的插件不算依赖方（它自己都不生效，拦不住卸载）。 */
    @Test
    void dependentsOfSkipsDisabledPlugins() {
        PluginRegistry registry = new PluginRegistry(configStore, menuStore, true);
        registry.register(pluginWithRequires("zeta", "beta"));
        registry.setEnabled("zeta", false);
        registry.register(plugin("beta"));

        assertTrue(registry.dependentsOf("beta").isEmpty(),
                "依赖方被禁用 → 它不算数，beta 可以卸");
    }

    // ── 视图委托（菜单 / 前端页面） ─────────────────────────────────────

    /** menus()：生效插件贡献菜单，平台级覆盖（隐藏/改名）应用后返回。 */
    @Test
    void menusApplyPlatformOverrides() {
        PluginRegistry registry = new PluginRegistry(configStore, menuStore, true);
        registry.register(pluginWithMenus("demo"));

        assertEquals(1, registry.menus().size(), "无覆盖 → 按清单下发");
        assertEquals("演示", registry.menus().get(0).get("title"));

        menuStore.replaceAll(List.of(Map.of("key", "demo.home", "title", "演示中心", "visible", true)));
        assertEquals("演示中心", registry.menus().get(0).get("title"), "改名覆盖生效");

        menuStore.replaceAll(List.of(Map.of("key", "demo.home", "visible", false)));
        assertTrue(registry.menus().isEmpty(), "隐藏后不再下发（但 menuConfig 仍看得到）");
        assertEquals(1, registry.menuConfig().size(), "配置页要看到被隐藏的项");
    }

    /** frontends()：生效插件声明的前端页面（routes + blocks）汇总下发。 */
    @Test
    void frontendsListDeclaredPages() {
        PluginRegistry registry = new PluginRegistry(configStore, menuStore, true);
        registry.register(plugin("bare"));
        registry.register(pluginWithFrontend("demo"));

        List<Map<String, Object>> frontends = registry.frontends();
        assertEquals(1, frontends.size(), "没声明页面的插件不出现");
        assertEquals("demo", frontends.get(0).get("id"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> routes = (List<Map<String, Object>>) frontends.get(0).get("routes");
        assertEquals("/demo", routes.get(0).get("path"));
    }

    // ── 钩子 / 事件 / 定时任务：没订阅就跳过 ────────────────────────────

    /** hooks()：只收声明了该钩子的生效插件；没声明的（整段缺失 / 声明里没这个钩子 / 值是空串）跳过。 */
    @Test
    void hooksReturnOnlyPluginsThatSubscribe() {
        PluginRegistry registry = new PluginRegistry(configStore, menuStore, true);
        PluginLoader.LoadedPlugin subscriber = plugin("demo");
        subscriber.manifest.hookHandlers = Map.of("plan.afterSave", "com.x.HookA");
        PluginLoader.LoadedPlugin silent = plugin("bare");
        silent.manifest.hookHandlers = null;
        PluginLoader.LoadedPlugin blank = plugin("blank");
        blank.manifest.hookHandlers = Map.of("plan.afterSave", "");   // 声明成空串也算没订阅
        registry.register(silent);
        registry.register(blank);
        registry.register(subscriber);

        List<Map<String, Object>> hits = registry.hooks("plan.afterSave");
        assertEquals(1, hits.size(), "只有订阅者入选");
        assertEquals("com.x.HookA", hits.get(0).get("handler"));
        assertTrue(registry.hooks("other.hook").isEmpty(), "没插件订阅 → 空（发布方什么也不做）");
    }

    /** eventHandlers()：同形——没订阅该事件的插件跳过（整段缺失 / 值是空串）。 */
    @Test
    void eventHandlersReturnOnlySubscribers() {
        PluginRegistry registry = new PluginRegistry(configStore, menuStore, true);
        PluginLoader.LoadedPlugin subscriber = plugin("demo");
        subscriber.manifest.eventHandlers = Map.of("task.done", "com.x.HandlerA");
        PluginLoader.LoadedPlugin silent = plugin("bare");
        silent.manifest.eventHandlers = null;
        PluginLoader.LoadedPlugin blank = plugin("blank");
        blank.manifest.eventHandlers = Map.of("task.done", "");   // 空串也算没订阅
        registry.register(silent);
        registry.register(blank);
        registry.register(subscriber);

        List<Map<String, Object>> hits = registry.eventHandlers("task.done");
        assertEquals(1, hits.size());
        assertEquals("com.x.HandlerA", hits.get(0).get("handler"));
        assertTrue(registry.eventHandlers("no.such.event").isEmpty(), "没订阅者 → 空");
    }

    /** scheduledTasks()：没声明定时任务的插件跳过；声明的按条目展开。 */
    @Test
    void scheduledTasksListPerPluginEntries() {
        PluginRegistry registry = new PluginRegistry(configStore, menuStore, true);
        PluginLoader.LoadedPlugin scheduler = plugin("demo");
        Map<String, Object> task = new LinkedHashMap<>();
        task.put("key", "demo.tick");
        task.put("cron", "0 0 3 * * *");
        task.put("handler", "com.x.T");
        scheduler.manifest.scheduledTasks = List.of(task);
        PluginLoader.LoadedPlugin silent = plugin("bare");
        silent.manifest.scheduledTasks = null;
        registry.register(silent);
        registry.register(scheduler);

        List<Map<String, Object>> tasks = registry.scheduledTasks();
        assertEquals(1, tasks.size(), "没声明的插件不产任务");
        @SuppressWarnings("unchecked")
        Map<String, Object> entry = (Map<String, Object>) tasks.get(0).get("task");
        assertEquals("demo.tick", entry.get("key"));
        assertEquals("demo", ((PluginLoader.LoadedPlugin) tasks.get(0).get("plugin")).manifest.id);
    }

    // ── classpathDepsOf（requires ∪ imports，S-233 包级可见） ───────────

    /**
     * 类路径依赖 = 硬依赖 requires ∪ 软依赖 imports，**去重保序**（requires 在前）。
     * 两段都缺失（null）→ 空表。
     */
    @Test
    void classpathDepsMergeRequiresAndImportsWithDedup() {
        PluginManifest bare = new PluginManifest();
        bare.requires = null;
        bare.imports = null;
        assertTrue(PluginRegistry.classpathDepsOf(bare).isEmpty(), "两段都缺 → 空");

        PluginManifest both = new PluginManifest();
        both.requires = List.of("artifact", "ops");
        both.imports = List.of("ops", "notification");
        assertEquals(List.of("artifact", "ops", "notification"),
                PluginRegistry.classpathDepsOf(both),
                "requires 在前，imports 里重复的只留一份");
    }

    /** requiresOf：清单缺失 requires 段 → 空表（不抛）。 */
    @Test
    void requiresOfTreatsMissingSectionAsEmpty() {
        PluginManifest manifest = new PluginManifest();
        manifest.requires = null;
        assertTrue(PluginRegistry.requiresOf(manifest).isEmpty());
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static PluginLoader.LoadedPlugin plugin(String id) {
        PluginManifest manifest = new PluginManifest();
        manifest.id = id;
        manifest.name = id;
        PluginLoader.LoadedPlugin plugin = new PluginLoader.LoadedPlugin();
        plugin.manifest = manifest;
        plugin.directory = Path.of("app/modules", id).toFile();
        return plugin;
    }

    private static PluginLoader.LoadedPlugin pluginWithRequires(String id, String... requires) {
        PluginLoader.LoadedPlugin plugin = plugin(id);
        plugin.manifest.requires = List.of(requires);
        return plugin;
    }

    private static PluginLoader.LoadedPlugin pluginWithMenus(String id) {
        PluginLoader.LoadedPlugin plugin = plugin(id);
        Map<String, Object> menu = new LinkedHashMap<>();
        menu.put("key", "demo.home");
        menu.put("title", "演示");
        menu.put("order", 10);
        menu.put("path", "/demo");
        plugin.manifest.menus = List.of(menu);
        return plugin;
    }

    private static PluginLoader.LoadedPlugin pluginWithFrontend(String id) {
        PluginLoader.LoadedPlugin plugin = plugin(id);
        Map<String, Object> route = new LinkedHashMap<>();
        route.put("key", "demo.list");
        route.put("path", "/demo");
        route.put("title", "演示页");
        plugin.manifest.frontend = Map.of("routes", List.of(route));
        return plugin;
    }
}
