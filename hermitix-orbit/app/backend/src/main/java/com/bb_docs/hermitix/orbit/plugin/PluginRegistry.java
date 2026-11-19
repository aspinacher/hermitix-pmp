package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.data.MenuConfigStore;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 插件注册表：持有**已装载的插件**与其**启停状态**，并对上层提供菜单 / 前端路由 / 列表三种视图。
 *
 * <p>启停状态持久化在 `sys_config`（键 `plugin.&lt;id&gt;.enabled`），因此重启后仍然生效；
 * 全局开关来自配置，关掉它一个插件都不算启用（用于验证「零插件形态」）。</p>
 *
 * <p>依赖关系（清单的 `requires`）在这里判定：**依赖未满足的插件不算启用**，
 * 于是它的菜单、页面与接口都不会对外出现。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class PluginRegistry {

    private final SystemConfigStore configStore;
    private final MenuConfigStore menuStore;
    private final boolean globalEnabled;
    private final List<PluginLoader.LoadedPlugin> plugins = new ArrayList<>();

    public PluginRegistry(SystemConfigStore configStore, MenuConfigStore menuStore, boolean globalEnabled) {
        this.configStore = configStore;
        this.menuStore = menuStore;
        this.globalEnabled = globalEnabled;
    }

    /**
     * 插件启停状态（`sys_config` 的 `plugin.<id>.enabled`）的**进程内缓存**。
     *
     * <p><b>为什么需要缓存</b>：启停判定原本每次都查一次库，而它在一���请求内会被**反复**调用——
     * {@link #active()}、{@link #missingDependencies(PluginManifest)}、{@link #roleGrants()}、
     * {@link #permissionScope(String)} 都依赖它，于是「查库次数 ≈ 插件数 × 权限码数 × 调用次数」。
     * 实测（2026-10-24）：单个项目级请求打出 **69356 条 SQL**，请求要 30s+ 才返回。
     * 平台级接口不进权限分支，少一层放大，故不显山露水。</p>
     *
     * <p><b>为什么缓存进程内而不是每次请求</b>：启停是**低频**操作（管理面手动触发），
     * 而判定是**高频**操作（每个请求几十上百次）。缓存失效点收敛在两处：
     * {@link #setEnabled(String, boolean)} 与 {@link #clear()}（热加载时调）——
     * 二者都会 {@link #invalidateEnabledCache()}，故「启停插件后菜单 / 权限立即变化」这条不变。</p>
     *
     * <p><b>与「不硬编码」的关系</b>：真源仍是 {@code sys_config}（可配、可改、跨环境一致），
     * 缓存只是**读取方式**的优化，不引入第二份真源。</p>
     */
    private volatile Map<String, Boolean> enabledCache;

    /** 启停缓存里的键前缀（与 {@link #setEnabled} 写入的键同源）。 */
    private static final String ENABLED_KEY_PREFIX = "plugin.";

    /** 启停缓存里的键后缀。 */
    private static final String ENABLED_KEY_SUFFIX = ".enabled";

    /**
     * 权限视图（权限树 / 作用域索引 / roleGrants 合并）及其缓存——见 {@link PluginPermissions}。
     *
     * <p>缓存失效点收敛在 {@link #clear()} / {@link #register(PluginLoader.LoadedPlugin)} /
     * {@link #setEnabled(String, boolean)}（装载集与启停都改变 `active()`）。</p>
     */
    private final PluginPermissions permissions = new PluginPermissions();

    /** 清空（重新扫描前调用）。 */
    public void clear() {
        plugins.clear();
        invalidateEnabledCache();
        permissions.invalidate();
    }

    /**
     * 失效启停缓存。
     *
     * <p>调用点：{@link #clear()}（插件热加载时）与 {@link #setEnabled(String, boolean)}（管理员启停时）。
     * 少这两处，缓存就会变成「改了配置不生效」的那类静默漂移。</p>
     */
    public void invalidateEnabledCache() {
        enabledCache = null;
    }

    /** 登记一个已装载的插件。 */
    public void register(PluginLoader.LoadedPlugin plugin) {
        plugins.add(plugin);
        // 清单变了：权限作用域索引与 roleGrants 合并结果都要重建
        permissions.invalidate();
    }

    /** 全部已装载插件（含被禁用的）。 */
    public List<PluginLoader.LoadedPlugin> all() {
        return plugins;
    }

    /** 某插件是否启用（全局开关 + 持久化状态）。 */
    public boolean isEnabled(String id) {
        if (!globalEnabled) {
            return false;
        }
        Boolean cached = enabledState().get(id);
        return cached == null || cached;
    }

    /**
     * 启停状态的**批量快照**（一次查库取全部 `plugin.*.enabled`），供本类内部高频判定复用。
     *
     * <p>没配的插件**不在表里**（缺省启用）——故不在快照里的 key 一律按「启用」判定。
     * 快照在 {@link #invalidateEnabledCache()} 时丢弃。</p>
     */
    private Map<String, Boolean> enabledState() {
        Map<String, Boolean> snapshot = enabledCache;
        if (snapshot != null) {
            return snapshot;
        }
        Map<String, Boolean> loaded = new LinkedHashMap<>();
        for (Map.Entry<String, String> row : configStore.all().entrySet()) {
            String key = row.getKey();
            if (key == null || !key.startsWith(ENABLED_KEY_PREFIX) || !key.endsWith(ENABLED_KEY_SUFFIX)) {
                continue;
            }
            String id = key.substring(ENABLED_KEY_PREFIX.length(),
                    key.length() - ENABLED_KEY_SUFFIX.length());
            loaded.put(id, Boolean.parseBoolean(row.getValue()));
        }
        enabledCache = loaded;
        return loaded;
    }

    /** 启用 / 禁用并持久化。 */
    public void setEnabled(String id, boolean enabled) {
        configStore.put(ENABLED_KEY_PREFIX + id + ENABLED_KEY_SUFFIX, String.valueOf(enabled));
        // 缓存必须失效：否则「禁用后菜单还在」——静默漂移，用户看不出原因。
        // 权限作用域索引与 roleGrants 缓存同理（都依赖 active()，启停改变它）。
        invalidateEnabledCache();
        permissions.invalidate();
    }

    /** 未满足的依赖（空表示依赖齐备）。 */
    public List<String> missingDependencies(PluginManifest manifest) {
        Set<String> enabledIds = new LinkedHashSet<>();
        for (PluginLoader.LoadedPlugin plugin : plugins) {
            if (isEnabled(plugin.manifest.id)) {
                enabledIds.add(plugin.manifest.id);
            }
        }
        List<String> missing = new ArrayList<>();
        for (String required : requiresOf(manifest)) {
            if (!enabledIds.contains(required)) {
                missing.add(required);
            }
        }
        return missing;
    }

    /** 生效中、且依赖指定插件的插件 id（卸载前用来拦一道，避免悄悄弄坏别人）。 */
    public List<String> dependentsOf(String id) {
        List<String> result = new ArrayList<>();
        for (PluginLoader.LoadedPlugin plugin : active()) {
            if (requiresOf(plugin.manifest).contains(id)) {
                result.add(plugin.manifest.id);
            }
        }
        result.sort(Comparator.naturalOrder());
        return result;
    }

    /** 生效的插件：已启用且依赖齐备。 */
    public List<PluginLoader.LoadedPlugin> active() {
        List<PluginLoader.LoadedPlugin> result = new ArrayList<>();
        for (PluginLoader.LoadedPlugin plugin : plugins) {
            if (isEnabled(plugin.manifest.id) && missingDependencies(plugin.manifest).isEmpty()) {
                result.add(plugin);
            }
        }
        return result;
    }

    /**
     * 生效插件贡献的菜单，**应用平台级覆盖后**返回（供导航渲染）——被隐藏的不下发。
     *
     * <p>覆盖只改「呈现」（名字/图标/顺序/是否显示），不改变菜单的归属与权限：
     * 隐藏一个菜单不会顺带放行或收紧它指向的页面。</p>
     */
    public List<Map<String, Object>> menus() {
        return PluginMenus.menus(active(), menuStore);
    }

    /**
     * **按调用者权限过滤后的**菜单（导航 / 布局清单都用它）。
     *
     * <p><b>为什么放在这里</b>：菜单要按权限点过滤这件事有**两处**消费者——外壳的
     * {@code GET /plugins/menus} 与布局的 {@code GET /layout/catalog}（可编排清单）。
     * 两处各写一份过滤，早晚分叉；且**漏一处就是越权**（登录用户看到无权访问的入口）。
     * 故过滤逻辑收敛到本类一处，两边都调它。</p>
     *
     * @param user 当前用户（null = 匿名，只放行无权限码要求的菜单）
     */
    public List<Map<String, Object>> menusFor(Map<String, Object> user) {
        return PluginMenus.menusFor(active(), menuStore, user);
    }

    /** 菜单配置视图请经 {@link #menuConfig()}；本类不再持有菜单覆盖与过滤逻辑（拆到 {@link PluginMenus}）。 */
    public List<Map<String, Object>> menuConfig() {
        return PluginMenus.menuConfig(active(), menuStore);
    }

    /** 清单视图（菜单 / 前端路由 / 覆盖 / 权限过滤）已拆到 {@link PluginMenus}。 */
    public List<Map<String, Object>> frontends() {
        return PluginMenus.frontends(active());
    }

    /**
     * **按调用者权限过滤后的**前端页面路由（外壳与布局清单都用它）。
     *
     * <p>与 {@link #menusFor(Map)} 同理：过滤只在一处实现，避免两处分叉导致越权。</p>
     */
    public List<Map<String, Object>> frontendsFor(Map<String, Object> user) {
        return PluginMenus.frontendsFor(active(), user);
    }

    /**
     * 生效插件声明的权限点，汇总成**三级树**（实现在 {@link PluginPermissions}）：
     * **模块（插件）→ 资源 → 操作**。
     *
     * <p>与菜单、前端路由一样，权限点也是「清单里声明、内核统一对外」——所以这个接口由内核提供，
     * 而不是让 rbac 插件再从库里读一份（那样就有两份、会漂移）。</p>
     */
    public List<Map<String, Object>> permissionTree() {
        return permissions.permissionTree(active());
    }

    /**
     * 权限点的**作用域**（实现在 {@link PluginPermissions}）：`PLATFORM`（只认系统角色，
     * 项目角色不能授予）或 `PROJECT`（缺省）。**认不出的权限码按 PLATFORM 处理**——
     * 宁可「项目角色授予不了」，也不要因为拼错码把平台权限下放。</p>
     */
    public String permissionScope(String permissionCode) {
        return permissions.permissionScope(permissionCode, active());
    }

    /** 该权限点能不能由**项目角色**授予。 */
    public boolean isProjectScoped(String permissionCode) {
        return "PROJECT".equals(permissionScope(permissionCode));
    }

    /** 从权限点定义推作用域的实现见 {@link PluginPermissions}。 */

    /**
     * 生效插件声明的某个钩子：`[{plugin, script}]`。
     *
     * <p>宿主按时机调用；多个插件都声明同一钩子时全部调用（内核不替插件决定谁优先）。</p>
     */
    public List<Map<String, Object>> hooks(String name) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (PluginLoader.LoadedPlugin plugin : active()) {
            String handler = plugin.manifest.hookHandlers == null ? null : plugin.manifest.hookHandlers.get(name);
            if (handler == null || handler.isEmpty()) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("plugin", plugin);
            item.put("handler", handler);
            result.add(item);
        }
        return result;
    }

    /**
     * 生效插件里**订阅了某个事件**的处理器：`[{plugin, handler}]`（与 {@link #hooks(String)} 同形）。
     *
     * <p>多个插件订阅同一事件时全部调用（内核不替插件决定谁先谁后）；**没有订阅者就返回空**，
     * 发布方因此什么也不做——这就是「插件未启用 → 联动自然失效」。</p>
     */
    public List<Map<String, Object>> eventHandlers(String event) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (PluginLoader.LoadedPlugin plugin : active()) {
            String handler = plugin.manifest.eventHandlers == null ? null : plugin.manifest.eventHandlers.get(event);
            if (handler == null || handler.isEmpty()) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("plugin", plugin);
            item.put("handler", handler);
            result.add(item);
        }
        return result;
    }

    /**
     * 生效插件声明的**定时任务**：`[{plugin, task:<条目>}]`（条目含 `key` / `cron` / `handler`）。
     *
     * <p>与 {@link #hooks(String)} / {@link #eventHandlers(String)} 同形——内核的 {@code TaskScheduler} 据此注册；
     * **没有插件声明就没有任务**（插件不装则能力不存在）。</p>
     */
    public List<Map<String, Object>> scheduledTasks() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (PluginLoader.LoadedPlugin plugin : active()) {
            List<Map<String, Object>> tasks = plugin.manifest.scheduledTasks;
            if (tasks == null) {
                continue;
            }
            for (Map<String, Object> task : tasks) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("plugin", plugin);
                item.put("task", task);
                result.add(item);
            }
        }
        return result;
    }

    /**
     * 生效插件声明的「角色 → 权限点」合并结果。
     *
     * <p>授权**从清单推导**、不另存一份：插件改了自己的 `roleGrants`，重启即生效，
     * 不会出现「库里还留着旧授权」这种漂移（见 {@link com.bb_docs.hermitix.orbit.security.RoleAuthorities}）。</p>
     */
    public Map<String, List<String>> roleGrants() {
        return permissions.roleGrants(active());
    }

    /** 插件列表（平台管理员用）：启停与装载状态、贡献的权限点与页面数。 */
    public List<Map<String, Object>> list() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (PluginLoader.LoadedPlugin plugin : plugins) {
            PluginManifest manifest = plugin.manifest;
            List<String> missing = missingDependencies(manifest);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", manifest.id);
            row.put("name", manifest.name);
            row.put("version", manifest.version);
            row.put("description", manifest.description);
            row.put("vendor", manifest.vendor);
            row.put("source", "DIRECTORY");
            row.put("enabled", isEnabled(manifest.id));
            row.put("loaded", missing.isEmpty());
            row.put("error", missing.isEmpty() ? null : "缺少依赖插件：" + String.join(", ", missing));
            row.put("permissionCount", manifest.permissions == null ? 0 : manifest.permissions.size());
            row.put("frontendPageCount", manifest.getFrontendRoutes().size());
            rows.add(row);
        }
        rows.sort(Comparator.comparing(row -> (String) row.get("id")));
        return rows;
    }

    /**
     * 清单声明的**硬依赖**插件 id（空则空列表）——依赖未满足 ⇒ 本插件整个不生效。
     *
     * <p><b>包级可见</b>（S-233）：{@link PluginRuntime} 的拓扑装载与类加载器串联要用它——
     * 同一件事（一处定义），不该两处各写一份。</p>
     */
    static List<String> requiresOf(PluginManifest manifest) {
        return manifest.requires == null ? List.of() : manifest.requires;
    }

    /**
     * 清单声明的**类路径依赖**插件 id（空则空列表）——
     * {@code requires}（硬门）∪ {@code imports}（软依赖）。
     *
     * <p><b>两者的区别</b>（S-233）：{@code requires} 未满足 ⇒ 本插件**整个不生效**；
     * {@code imports} 未满足 ⇒ 本插件**照常生效**，只有真正用到那条能力的路径才报
     * 明确错误（点用点检）。但**两者都要把对方的类加载器接进本插件的父链**——
     * 否则 jar 态下 {@code import} 不到它的类。</p>
     */
    static List<String> classpathDepsOf(PluginManifest manifest) {
        List<String> out = new ArrayList<>(requiresOf(manifest));
        List<String> imports = manifest.imports;
        if (imports != null) {
            for (String id : imports) {
                if (!out.contains(id)) {
                    out.add(id);
                }
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> childrenOf(Map<String, Object> menu) {
        Object children = menu.get("children");
        return children instanceof List ? (List<Map<String, Object>>) children : List.of();
    }
}
