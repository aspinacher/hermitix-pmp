package com.bb_docs.hermitix.orbit.plugin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 插件贡献的**权限视图**：权限点三级树、权限码→作用域索引、「角色 → 权限点」清单合并。
 *
 * <p>从 {@link PluginRegistry} 拆出（后者超出行数上限）：这一族只回答「平台有哪些权限点、
 * 各是什么作用域、默认授给哪些角色」——全部从插件清单推导，不在库里另存一份。</p>
 *
 * <p><b>资源段中文名</b>（S-83）：由插件清单声明（{@code permissions[].resourceName}）；
 * 未声明的回落为「该资源段 {@code :view} 权限点的 {@code name}」（清单里的 name 已是中文）；
 * 再没有才回落为最后一段码。**内核不维护资源段名映射表**——那是「内核替插件猜自己的
 * 资源段叫什么」，新插件不收录就显示英文码（旧表实测漏了 chaos / daily / docs…）。</p>
 *
 * @author aspinacher
 * @since 2026-10-24
 */
final class PluginPermissions {

    /**
     * 权限码 → 作用域的索引（S-81 ②）与 roleGrants 合并结果缓存（S-81 ③）。
     *
     * <p>两者都只依赖**生效插件**的清单，装载集 / 启停变化时由注册表调
     * {@link #invalidate()} 重建——「启停插件后权限立即变化」的不变量由失效点保证。</p>
     */
    private volatile Map<String, String> scopeIndex;
    private volatile Map<String, List<String>> roleGrantsCache;

    PluginPermissions() {
    }

    /** 清单变了（装载集 / 启停变化）——缓存全部丢弃，下次访问重建。 */
    void invalidate() {
        scopeIndex = null;
        roleGrantsCache = null;
    }

    /**
     * 生效插件声明的权限点，汇总成**三级树**：**模块（插件）→ 资源 → 操作**。
     *
     * <p>分组节点的 {@code code} 是**合成键**（`module:<插件id>` / `res:<插件id>:<资源段>`）并带
     * {@code group:true} 标记——**不是真实权限点**。前端用它做勾选级联，保存时按 `module:` / `res:`
     * 前缀剔除，故分组名怎么变都不影响保存契约。</p>
     */
    List<Map<String, Object>> permissionTree(List<PluginLoader.LoadedPlugin> active) {
        List<Map<String, Object>> roots = new ArrayList<>();
        for (PluginLoader.LoadedPlugin plugin : active) {
            List<Map<String, Object>> definitions = plugin.manifest.permissions;
            if (definitions == null || definitions.isEmpty()) {
                continue;
            }
            String pluginId = plugin.manifest.id;
            String moduleName = plugin.manifest.name == null || plugin.manifest.name.isBlank()
                    ? pluginId : plugin.manifest.name;
            Map<String, Object> module = groupNode("module:" + pluginId, moduleName);
            List<Map<String, Object>> moduleChildren = childrenOf(module);
            // 模块内按「资源段」再分一层
            Map<String, Map<String, Object>> resources = new LinkedHashMap<>();
            for (Map<String, Object> definition : definitions) {
                String code = (String) definition.get("code");
                if (code == null || code.isEmpty()) {
                    continue;
                }
                int colon = code.lastIndexOf(':');
                String resourceCode = colon > 0 ? code.substring(0, colon) : code;
                Map<String, Object> resource = resources.get(resourceCode);
                if (resource == null) {
                    resource = groupNode("res:" + pluginId + ":" + resourceCode,
                            resourceName(resourceCode, definitions));
                    resources.put(resourceCode, resource);
                    moduleChildren.add(resource);
                }
                Map<String, Object> leaf = new LinkedHashMap<>();
                leaf.put("code", code);
                Object name = definition.get("name");
                leaf.put("name", name == null ? code : name);
                // 权限点的**作用域**：PLATFORM（只认系统角色）/ PROJECT（项目角色也能拿，缺省）
                leaf.put("scope", scopeOf(definition));
                leaf.put("children", new ArrayList<>());
                childrenOf(resource).add(leaf);
            }
            if (!moduleChildren.isEmpty()) {
                roots.add(module);
            }
        }
        return roots;
    }

    /**
     * 资源段 → 中文名（S-83）：三级回落。
     *
     * <ol>
     *   <li>清单显式声明 {@code permissions[].resourceName}——插件最清楚自己的资源叫什么；</li>
     *   <li>该资源段 {@code :view} 权限点的 {@code name}（清单里的 name 已是中文，
     *       如 {@code case:view} 的「查看用例」→「用例」）；</li>
     *   <li>最后一段码（实在没声明时的兜底）。</li>
     * </ol>
     */
    private static String resourceName(String resourceCode, List<Map<String, Object>> definitions) {
        // ① 清单显式声明
        for (Map<String, Object> definition : definitions) {
            Object code = definition.get("code");
            if (code == null || !resourceCode.equals(resourceSegmentOf(code.toString()))) {
                continue;
            }
            Object declared = definition.get("resourceName");
            if (declared != null && !declared.toString().isBlank()) {
                return declared.toString();
            }
        }
        // ② 该资源段 :view 权限点的 name
        String viewName = nameOfCode(definitions, resourceCode + ":view");
        if (viewName != null && viewName.startsWith("查看")) {
            return viewName.substring("查看".length());
        }
        if (viewName != null) {
            return viewName;
        }
        // ③ 最后一段码
        int colon = resourceCode.lastIndexOf(':');
        return colon >= 0 ? resourceCode.substring(colon + 1) : resourceCode;
    }

    /** 权限码的资源段（最后一个冒号之前；没有冒号就是整码）。 */
    private static String resourceSegmentOf(String code) {
        int colon = code.lastIndexOf(':');
        return colon > 0 ? code.substring(0, colon) : code;
    }

    /** 在清单里找某权限码的 name；没有返回 null。 */
    private static String nameOfCode(List<Map<String, Object>> definitions, String wanted) {
        for (Map<String, Object> definition : definitions) {
            if (wanted.equals(definition.get("code"))) {
                Object name = definition.get("name");
                return name == null ? null : name.toString();
            }
        }
        return null;
    }

    /**
     * 权限点的**作用域**：`PLATFORM`（只认系统角色，项目角色不能授予）或 `PROJECT`（缺省）。
     *
     * <p>约定：清单里 {@code permissions[].scope} 显式写了就以它为准；否则以 `system:` 前缀的
     * 权限点视为平台级（用户管理 / 角色管理 / 审计等）。**认不出的权限码按 PLATFORM 处理**——
     * 宁可「项目角色授予不了」，也不要因为拼错码把平台权限下放。</p>
     */
    String permissionScope(String permissionCode, List<PluginLoader.LoadedPlugin> active) {
        if (permissionCode == null || permissionCode.isEmpty()) {
            return "PLATFORM";
        }
        String scope = scopeIndexOf(active).get(permissionCode);
        return scope == null ? "PLATFORM" : scope;
    }

    /**
     * 权限码 → 作用域索引：一次遍历**生效插件**的全部权限点（缓存于 {@link #scopeIndex}）。
     *
     * <p>只认生效插件——禁用插件的码不在索引里，回落 {@code PLATFORM}（项目角色授予不了，
     * 权限随启停一起收回）。多个插件声明同一码时后来者覆盖（撞码本身是清单错误）。</p>
     */
    private Map<String, String> scopeIndexOf(List<PluginLoader.LoadedPlugin> active) {
        Map<String, String> index = scopeIndex;
        if (index != null) {
            return index;
        }
        Map<String, String> built = new LinkedHashMap<>();
        for (PluginLoader.LoadedPlugin plugin : active) {
            if (plugin.manifest.permissions == null) {
                continue;
            }
            for (Map<String, Object> definition : plugin.manifest.permissions) {
                Object code = definition.get("code");
                if (code != null && !code.toString().isEmpty()) {
                    built.put(code.toString(), scopeOf(definition));
                }
            }
        }
        scopeIndex = built;
        return built;
    }

    /** 从权限点定义推作用域：显式 `scope` 优先，否则看 `system:` 前缀，缺省 `PROJECT`。 */
    private static String scopeOf(Map<String, Object> definition) {
        Object scope = definition.get("scope");
        if (scope != null && !scope.toString().trim().isEmpty()) {
            return scope.toString().trim().toUpperCase();
        }
        Object code = definition.get("code");
        return code != null && code.toString().startsWith("system:") ? "PLATFORM" : "PROJECT";
    }

    /**
     * 生效插件声明的「角色 → 权限点」合并结果（缓存于 {@link #roleGrantsCache}）。
     *
     * <p>授权**从清单推导**、不另存一份：插件改了自己的 `roleGrants`，重启即生效，
     * 不会出现「库里还留着旧授权」这种漂移。消费方只读，故缓存同一实例直接返回。</p>
     */
    Map<String, List<String>> roleGrants(List<PluginLoader.LoadedPlugin> active) {
        Map<String, List<String>> cached = roleGrantsCache;
        if (cached != null) {
            return cached;
        }
        Map<String, List<String>> merged = new LinkedHashMap<>();
        for (PluginLoader.LoadedPlugin plugin : active) {
            Map<String, List<String>> grants = plugin.manifest.roleGrants;
            if (grants == null) {
                continue;
            }
            grants.forEach((role, codes) ->
                    merged.computeIfAbsent(role, ignored -> new ArrayList<>())
                            .addAll(codes == null ? List.of() : codes));
        }
        roleGrantsCache = merged;
        return merged;
    }

    /** 分组节点（模块 / 资源）：`code` 是合成键，`group:true` 便于前端剔除。 */
    private static Map<String, Object> groupNode(String key, String name) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("code", key);
        node.put("name", name);
        node.put("group", Boolean.TRUE);
        node.put("children", new ArrayList<>());
        return node;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> childrenOf(Map<String, Object> node) {
        Object children = node.get("children");
        return children instanceof List ? (List<Map<String, Object>>) children : List.of();
    }
}
