package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.data.MenuConfigStore;
import com.bb_docs.hermitix.orbit.security.Authenticator;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 插件贡献的**导航视图**：菜单（含平台级覆盖）与前端页面路由，及其**按调用者权限的过滤**。
 *
 * <p>从 {@link PluginRegistry} 拆出（后者超出行数上限）：这一族只做「把生效插件的清单
 * 转成导航可用的形状」这一件事，输入是生效插件列表与覆盖值，输出是菜单树 / 路由列表。</p>
 *
 * <p><b>过滤只在一处</b>：菜单按权限过滤有**两处**消费者——外壳的 {@code GET /plugins/menus}
 * 与布局的 {@code GET /layout/catalog}。两处各写一份过滤，早晚分叉；且**漏一处就是越权**
 * （登录用户看到无权访问的入口）。故过滤逻辑收敛到这里，两处都经它。</p>
 *
 * @author aspinacher
 * @since 2026-10-24
 */
final class PluginMenus {

    private PluginMenus() {
    }

    /** 生效插件贡献的菜单，**应用平台级覆盖后**返回——被隐藏的不下发。 */
    static List<Map<String, Object>> menus(List<PluginLoader.LoadedPlugin> active, MenuConfigStore menuStore) {
        return applyOverrides(declaredMenus(active), menuStore.all(), false);
    }

    /** **按调用者权限过滤后的**菜单（导航 / 布局清单都用它）。 */
    static List<Map<String, Object>> menusFor(List<PluginLoader.LoadedPlugin> active,
                                              MenuConfigStore menuStore, Map<String, Object> user) {
        return filterMenus(menus(active, menuStore), user);
    }

    /**
     * 菜单配置视图：**全部**菜单（含被隐藏的）带上当前生效值，供系统设置里的菜单配置页编辑。
     *
     * <p>配置页必须看得到被隐藏的项，否则没法再把它显示回来。</p>
     */
    static List<Map<String, Object>> menuConfig(List<PluginLoader.LoadedPlugin> active, MenuConfigStore menuStore) {
        return applyOverrides(declaredMenus(active), menuStore.all(), true);
    }

    /** 生效插件贡献的前端页面路由：`[{id, name, routes:[...]}]`。 */
    static List<Map<String, Object>> frontends(List<PluginLoader.LoadedPlugin> active) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (PluginLoader.LoadedPlugin plugin : active) {
            List<Map<String, Object>> routes = plugin.manifest.getFrontendRoutes();
            List<Map<String, Object>> blocks = plugin.manifest.getFrontendBlocks();
            if (routes.isEmpty() && blocks.isEmpty()) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", plugin.manifest.id);
            item.put("name", plugin.manifest.name == null || plugin.manifest.name.isEmpty()
                    ? plugin.manifest.id : plugin.manifest.name);
            // 资源可见域（S-98a）：插件声明它用哪类平台级资源，透传给前端按域过滤（空＝不声明）
            if (plugin.manifest.resourceDomain != null && !plugin.manifest.resourceDomain.isEmpty()) {
                item.put("resourceDomain", plugin.manifest.resourceDomain);
            }
            item.put("routes", routes);
            // **可摆放的块**（S-232 P4）：页面配置按 key 引用它们。
            // 与路由一起下发——前端要**同时**知道「有哪些页面」与「有哪些块」。
            item.put("blocks", blocks);
            result.add(item);
        }
        return result;
    }

    /** **按调用者权限过滤后的**前端页面路由（外壳与布局清单都用它）。 */
    static List<Map<String, Object>> frontendsFor(List<PluginLoader.LoadedPlugin> active, Map<String, Object> user) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> frontend : frontends(active)) {
            Object routesValue = frontend.get("routes");
            List<Map<String, Object>> routes = routesValue instanceof List
                    ? (List<Map<String, Object>>) routesValue : List.of();
            List<Map<String, Object>> kept = new ArrayList<>();
            for (Map<String, Object> route : routes) {
                if (allowed((String) route.get("permission"), user)) {
                    kept.add(route);
                }
            }
            // **块**同样按权限过滤（S-232 P4）：没权限的块不该出现在配置候选里
            Object blocksValue = frontend.get("blocks");
            List<Map<String, Object>> blocks = blocksValue instanceof List
                    ? (List<Map<String, Object>>) blocksValue : List.of();
            List<Map<String, Object>> keptBlocks = new ArrayList<>();
            for (Map<String, Object> block : blocks) {
                if (allowed((String) block.get("permission"), user)) {
                    keptBlocks.add(block);
                }
            }
            if (kept.isEmpty() && keptBlocks.isEmpty()) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", frontend.get("id"));
            item.put("name", frontend.get("name"));
            if (frontend.get("resourceDomain") != null) {
                item.put("resourceDomain", frontend.get("resourceDomain"));
            }
            item.put("routes", kept);
            item.put("blocks", keptBlocks);
            result.add(item);
        }
        return result;
    }

    /** 清单里声明的菜单（未应用覆盖）。 */
    private static List<Map<String, Object>> declaredMenus(List<PluginLoader.LoadedPlugin> active) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (PluginLoader.LoadedPlugin plugin : active) {
            if (plugin.manifest.menus != null) {
                result.addAll(plugin.manifest.menus);
            }
        }
        return result;
    }

    /** 菜单按权限点过滤：无权限码要求 → 放行；否则看用户是否拥有（ADMIN 全量）。 */
    private static List<Map<String, Object>> filterMenus(List<Map<String, Object>> menus,
                                                         Map<String, Object> user) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> menu : menus) {
            if (!allowed((String) menu.get("permission"), user)) {
                continue;
            }
            Map<String, Object> copy = new LinkedHashMap<>(menu);
            Object childrenValue = menu.get("children");
            List<Map<String, Object>> children = childrenValue instanceof List
                    ? (List<Map<String, Object>>) childrenValue : List.of();
            if (!children.isEmpty()) {
                List<Map<String, Object>> kept = filterMenus(children, user);
                if (kept.isEmpty()) {
                    continue;
                }
                copy.put("children", kept);
            }
            result.add(copy);
        }
        return result;
    }

    /** 权限判定：无权限码要求 → 放行；否则看是否拥有（ADMIN 全量）。 */
    private static boolean allowed(String permission, Map<String, Object> user) {
        return permission == null || permission.isEmpty()
                || Authenticator.hasAuthority(user, permission);
    }

    /**
     * 把覆盖值套到菜单树上。
     *
     * @param includeHidden true = 保留被隐藏的项（配置页用），false = 剔除（导航用）
     */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> applyOverrides(List<Map<String, Object>> menus,
                                                            Map<String, Map<String, Object>> overrides,
                                                            boolean includeHidden) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> menu : menus) {
            String key = (String) menu.get("key");
            Map<String, Object> override = key == null ? null : overrides.get(key);
            boolean visible = override == null || override.get("visible") == null
                    || truthy(override.get("visible"));
            if (!visible && !includeHidden) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>(menu);
            if (override != null) {
                if (override.get("title") != null) {
                    item.put("title", override.get("title"));
                }
                if (override.get("icon") != null) {
                    item.put("icon", override.get("icon"));
                }
                if (override.get("orderIndex") != null) {
                    item.put("order", override.get("orderIndex"));
                }
            }
            item.put("visible", visible);
            List<Map<String, Object>> children = childrenOf(menu);
            if (!children.isEmpty()) {
                List<Map<String, Object>> kept = applyOverrides(children, overrides, includeHidden);
                if (kept.isEmpty() && !includeHidden) {
                    continue;
                }
                item.put("children", kept);
            }
            result.add(item);
        }
        result.sort(Comparator.comparingInt(row -> {
            Object order = row.get("order");
            return order == null ? 0 : ((Number) order).intValue();
        }));
        return result;
    }

    private static boolean truthy(Object value) {
        if (value == null) {
            return true;
        }
        return value instanceof Boolean ? (Boolean) value : ((Number) value).intValue() != 0;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> childrenOf(Map<String, Object> menu) {
        Object children = menu.get("children");
        return children instanceof List ? (List<Map<String, Object>>) children : List.of();
    }
}
