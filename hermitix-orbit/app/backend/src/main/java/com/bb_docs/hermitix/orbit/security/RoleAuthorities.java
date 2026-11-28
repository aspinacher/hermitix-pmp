package com.bb_docs.hermitix.orbit.security;

import com.bb_docs.hermitix.orbit.plugin.PluginRegistry;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 角色 → 权限点：**从插件清单推导**，而不是另存一份。
 *
 * <p>清单里已经声明了「有哪些权限点」（`permissions`）与「哪个角色拿到哪些」（`roleGrants`），
 * 所以内核不必再维护一张同步表——直接按用户所属角色把清单里的授权并起来即可。
 * 好处是不会漂移：插件改了自己的 `roleGrants`，重启后立即生效，不存在「库里还留着旧授权」。</p>
 *
 * <p>只有**生效中**（已启用且依赖齐备）的插件参与计算：禁用插件应当连带收回它的权限，
 * 这与「菜单/页面随启停一起消失」是同一条规则。</p>
 *
 * <p>授权有**两个来源**，缺一不可：</p>
 * <ol>
 *   <li>插件清单的 `roleGrants`——内置角色的默认授权（如 `VIEWER` 能看用例）；改清单即生效；</li>
 *   <li>库里的 `sys_role_permission`——**角色页勾选的结果**（见 {@link RolePermissionStore}）。
 *       自定义角色完全靠它：早先只认清单，于是「界面上勾了权限点却不生效」。</li>
 * </ol>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class RoleAuthorities {

    private final PluginRegistry registry;
    /** 库里（`sys_role_permission`）的角色授权：角色页勾选的结果 */
    private final RolePermissionStore store;
    /** 库里（`sys_project_role_permission`）的**项目角色**授权：项目角色的权限点 */
    private final ProjectRoleStore projectRoleStore;

    public RoleAuthorities(PluginRegistry registry, RolePermissionStore store) {
        this(registry, store, null);
    }

    public RoleAuthorities(PluginRegistry registry, RolePermissionStore store, ProjectRoleStore projectRoleStore) {
        this.registry = registry;
        this.store = store;
        this.projectRoleStore = projectRoleStore;
    }

    /** 这些角色合起来拥有的权限点（去重）：插件清单的默认授权 ∪ 库里勾选的授权。 */
    public Set<String> permissionsOf(List<String> roles) {
        Set<String> permissions = new LinkedHashSet<>();
        if (roles == null || roles.isEmpty()) {
            return permissions;
        }
        Map<String, List<String>> grants = registry.roleGrants();
        for (String role : roles) {
            List<String> codes = grants.get(role);
            if (codes != null) {
                permissions.addAll(codes);
            }
        }
        permissions.addAll(store.permissionsOfRoles(roles));
        expand(permissions);
        return permissions;
    }

    /**
     * 某个**项目角色**在该项目内额外带来的权限点（**只算项目级**的权限点）。
     *
     * <p>用户在某项目的有效权限 = 其系统角色的权限点 ∪ 这个集合。平台级（`PLATFORM`）权限点
     * 永远不由项目角色授予——否则「把 system:role:manage 勾给项目角色」就成了提权漏洞。</p>
     *
     * @param projectRoleCode 项目角色码（如 `MAINTAINER`）；空 / `GUEST` 返回空集合
     */
    public Set<String> projectPermissionsOf(String projectRoleCode) {
        Set<String> result = new LinkedHashSet<>();
        if (projectRoleStore == null || projectRoleCode == null || projectRoleCode.isEmpty()
                || ProjectResolver.GUEST_ROLE.equals(projectRoleCode)) {
            return result;
        }
        for (String code : projectRoleStore.permissionsOf(projectRoleCode)) {
            if (registry.isProjectScoped(code)) {
                result.add(code);
            }
        }
        expand(result);
        return result;
    }

    /**
     * 权限点的**伞形展开**（H-3 操作级细分的向后兼容）：`X:manage`（含 `X:manage:project`）同时蕴含
     * `X:create` / `X:edit` / `X:delete`。
     *
     * <p>于是既能把写操作细分为增 / 改 / 删三个权限点，又**不破坏既有授权**——只授了模块级 `manage`
     * 的内置角色与库里既有自定义角色，照常拥有全部写权限（新码由 `manage` 派生而来）。</p>
     */
    static void expand(Set<String> permissions) {
        List<String> derived = new java.util.ArrayList<>();
        for (String code : permissions) {
            String prefix;
            String suffix;
            if (code.endsWith(":manage")) {
                prefix = code.substring(0, code.length() - ":manage".length());
                suffix = "";
            } else if (code.contains(":manage:")) {
                int at = code.indexOf(":manage:");
                prefix = code.substring(0, at);
                suffix = code.substring(at + ":manage".length());
            } else {
                continue;
            }
            derived.add(prefix + ":create" + suffix);
            derived.add(prefix + ":edit" + suffix);
            derived.add(prefix + ":delete" + suffix);
            if (code.equals("defect:manage")) {
                // M11 新增的细粒度码必须继承旧授权，包括宿主前端路由使用的 category:manage。
                derived.add("defect:transition");
                derived.add("defect:link");
                derived.add("defect:attachment");
                derived.add("defect:category:manage");
                derived.add("defect:external:manage");
            }
        }
        permissions.addAll(derived);
    }

    /** 该权限点能否由项目角色授予（转发到注册表）。 */
    public boolean isProjectScoped(String permissionCode) {
        return registry.isProjectScoped(permissionCode);
    }
}
