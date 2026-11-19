package com.bb_docs.hermitix.orbit.security;

import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 项目角色 → 权限点（读表 `sys_project_role_permission`）。
 *
 * <p>用户在某项目的**有效权限** = 其系统角色的权限点 ∪ 其项目角色的权限点。
 * 系统角色那部分由 {@link RoleAuthorities} 汇总；项目角色这部分的权限点由这里读。</p>
 *
 * <p>与 {@link RolePermissionStore} 一样：**每次读库、不缓存**（授权要在下一个请求立刻生效，
 * 小表 + 索引，代价可忽略）；**表缺失按「无授权」处理**——内核表在首启就会建，
 * 但老库升级时若还没跑到建表语句，也不能让请求失败。</p>
 *
 * @author aspinacher
 * @since 2026-10-07
 */
public class ProjectRoleStore {

    private static final Logger log = LoggerFactory.getLogger(ProjectRoleStore.class);

    private final DataAccess dataAccess;

    /** 插件注册表：表无行时回落到清单 roleGrants 推导的内置授权（S-54）。可为 null（测试场景）。 */
    private final com.bb_docs.hermitix.orbit.plugin.PluginRegistry registry;

    /**
     * 兜底开关（S-54 不硬编码收口）：`rbac.projectRole.manifestFallback`，缺省 true。
     * 关掉后表空即零权限（有人想把「默认授权」完全交给管理员显式配置时用）——
     * 兜底语义不再写死在代码里，由 sys_config 管（基础配置页可改，热读不缓存）。
     */
    private final com.bb_docs.hermitix.orbit.data.SystemConfigStore configStore;

    /** 读失败只警告一次，之后静默 */
    private volatile boolean warned;

    public ProjectRoleStore(DataAccess dataAccess) {
        this(dataAccess, null, null);
    }

    public ProjectRoleStore(DataAccess dataAccess, com.bb_docs.hermitix.orbit.plugin.PluginRegistry registry) {
        this(dataAccess, registry, null);
    }

    public ProjectRoleStore(DataAccess dataAccess, com.bb_docs.hermitix.orbit.plugin.PluginRegistry registry,
                            com.bb_docs.hermitix.orbit.data.SystemConfigStore configStore) {
        this.dataAccess = dataAccess;
        this.registry = registry;
        this.configStore = configStore;
    }

    /** 兜底是否启用：配置缺省 true；显式 false（不区分大小写）才关。 */
    private boolean manifestFallbackEnabled() {
        if (configStore == null) {
            return true;
        }
        String value = configStore.get("rbac.projectRole.manifestFallback", "true");
        return !"false".equalsIgnoreCase(value == null ? "" : value.trim());
    }

    /**
     * 某个项目角色被授予的权限点（去重，保持顺序）。
     *
     * <p><b>S-54（上游 P-47）兜底</b>：DDL 只种 sys_project_role 三行、从不往
     * sys_project_role_permission 插行——表 0 行时非管理员权限恒空（写按钮整块消失）。
     * 故表无行回落到各插件清单 roleGrants 的合并结果；一旦管理员保存过该角色的权限（表有行），
     * 以表为准（可改可控，默认不散在代码里）。</p>
     */
    public Set<String> permissionsOf(String roleCode) {
        Set<String> codes = new LinkedHashSet<>();
        if (roleCode == null || roleCode.isEmpty()) {
            return codes;
        }
        boolean dbEmpty = true;
        try {
            for (Map<String, Object> row : dataAccess.list(
                    SqlCatalog.sql("kernel.projectRolePermission.byRole"),
                    List.of(roleCode))) {
                Object code = row.get("permissionCode");
                if (code != null) {
                    codes.add(code.toString());
                    dbEmpty = false;
                }
            }
        } catch (Exception ex) {
            if (!warned) {
                warned = true;
                log.warn("读 sys_project_role_permission 失败，按「项目角色无授权」处理：{}", ex.getMessage());
            }
            return Set.of();
        }
        if (!dbEmpty) {
            return codes;
        }
        if (registry != null && manifestFallbackEnabled()) {
            List<String> builtin = registry.roleGrants().get(roleCode);
            if (builtin != null) {
                codes.addAll(builtin);
            }
        }
        return codes;
    }
}
