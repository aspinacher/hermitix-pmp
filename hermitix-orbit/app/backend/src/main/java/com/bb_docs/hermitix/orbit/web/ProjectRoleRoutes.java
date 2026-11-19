package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.plugin.PluginRegistry;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * **项目角色**的内核路由：列表 / 增删改 / 授权，外加「我在本项目的有效权限」。
 *
 * <p>项目角色是**项目范围**的角色，挂项目级权限点；用户在某项目的有效权限 =
 * 系统角色的权限点 ∪ 该项目角色的权限点（见 {@code security/RoleAuthorities}）。
 * 它替代了早先那条「基础配置字符串 `project.roles`」——字符串没有权限点，且与系统角色各自为政。</p>
 *
 * <p><b>授权</b>：列表对登录用户开放（「成员」下拉要用）；**增删改与授权要求平台管理员**。
 * 授权时只接受**项目级**权限点（{@code scope=PROJECT}）——平台级权限点上不了项目角色，
 * 否则就是提权漏洞。</p>
 *
 * @author aspinacher
 * @since 2026-10-07
 */
class ProjectRoleRoutes {

    /** 角色编码：大写字母开头，可含数字与下划线（与系统角色一致） */
    private static final Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]*$");

    private final PluginRegistry registry;
    private final com.bb_docs.hermitix.orbit.data.ProjectRoleAdminStore roleAdmin;
    private final com.bb_docs.hermitix.orbit.data.ProjectMemberStore members;

    ProjectRoleRoutes(PluginRegistry registry, com.bb_docs.hermitix.orbit.data.ProjectRoleAdminStore roleAdmin,
                      com.bb_docs.hermitix.orbit.data.ProjectMemberStore members) {
        this.registry = registry;
        this.roleAdmin = roleAdmin;
        this.members = members;
    }

    void register(Router router) {
        router.add("GET", "/api/v1/project-roles", ctx -> list(ctx));
        router.add("POST", "/api/v1/project-roles", ctx -> create(ctx));
        router.add("PUT", "/api/v1/project-roles/{id}", ctx -> update(ctx));
        router.add("DELETE", "/api/v1/project-roles/{id}", ctx -> remove(ctx));
        router.add("POST", "/api/v1/project-roles/{id}/permissions", ctx -> assign(ctx));
        router.add("DELETE", "/api/v1/project-roles/{id}/permissions", ctx -> resetPermissions(ctx));
        // 「我在本项目的有效权限」：前端切工作空间后据此刷新按钮可见性
        router.add("GET", "/api/v1/projects/{slug}/my-permissions", ctx -> myPermissions(ctx));
    }

    /** 项目角色列表：带权限点与**引用它的成员数**（删除前能看到有多少人在用）。 */
    private Object list(ScriptContext ctx) {
        List<Map<String, Object>> roles = roleAdmin.all();

        Map<String, List<String>> permissions = new LinkedHashMap<>();
        for (Map<String, Object> row : roleAdmin.permissionsAll()) {
            permissions.computeIfAbsent((String) row.get("roleCode"), ignored -> new ArrayList<>())
                    .add((String) row.get("permissionCode"));
        }
        Map<String, Integer> memberCounts = new LinkedHashMap<>();
        for (Map<String, Object> row : members.roleCounts()) {
            memberCounts.put((String) row.get("roleCode"), ((Number) row.get("cnt")).intValue());
        }
        for (Map<String, Object> row : roles) {
            String code = (String) row.get("code");
            row.put("builtin", !Integer.valueOf(0).equals(toInt(row.get("builtin"))));
            row.put("permissionCodes", permissions.getOrDefault(code, List.of()));
            row.put("memberCount", memberCounts.getOrDefault(code, 0));
        }
        return ctx.ok(roles);
    }

    private Object create(ScriptContext ctx) {
        requireAdmin(ctx);
        Map<String, Object> body = ctx.request.body();
        String code = text(body.get("code"));
        String name = text(body.get("name"));
        if (code == null || !CODE.matcher(code).matches()) {
            throw ApiException.invalid("角色编码需大写字母开头，可含数字与下划线");
        }
        if (name == null) {
            throw ApiException.invalid("请填写角色名称");
        }
        if (roleAdmin.idByCode(code) != null) {
            throw ApiException.conflict("角色编码已存在");
        }
        long id = roleAdmin.insert(code, name, text(body.get("description")));
        return ctx.ok(Map.of("id", id, "code", code));
    }

    private Object update(ScriptContext ctx) {
        requireAdmin(ctx);
        long id = ctx.pathId("id");
        Map<String, Object> body = ctx.request.body();
        String name = text(body.get("name"));
        if (name == null) {
            throw ApiException.invalid("请填写角色名称");
        }
        int changed = roleAdmin.update(name, text(body.get("description")), id);
        if (changed == 0) {
            throw ApiException.notFound("项目角色不存在");
        }
        return ctx.ok(Map.of("updated", true));
    }

    private Object remove(ScriptContext ctx) {
        requireAdmin(ctx);
        long id = ctx.pathId("id");
        Map<String, Object> role = roleAdmin.codeBuiltinById(id);
        if (role == null) {
            throw ApiException.notFound("项目角色不存在");
        }
        if (!Integer.valueOf(0).equals(toInt(role.get("builtin")))) {
            throw ApiException.business("内置项目角色不能删除");
        }
        String code = (String) role.get("code");
        if (members.countByRole(code) > 0) {
            throw ApiException.conflict("还有成员在使用该角色，先改派他们再删除");
        }
        roleAdmin.delete(id);
        roleAdmin.deletePermissionsByRole(code);
        return ctx.ok(Map.of("deleted", true));
    }

    /**
     * 重置为清单默认：清掉该角色的表行——读侧即自动回落 roleGrants 兜底（S-54）。
     * 覆写（assign）之后想回到插件声明的默认，不用手工重抄一遍。
     */
    private Object resetPermissions(ScriptContext ctx) {
        requireAdmin(ctx);
        long id = ctx.pathId("id");
        Map<String, Object> role = roleAdmin.codeById(id);
        if (role == null) {
            throw ApiException.notFound("项目角色不存在");
        }
        String code = (String) role.get("code");
        roleAdmin.deletePermissionsByRole(code);
        return ctx.ok(Map.of("roleCode", code, "reset", true));
    }

    /** 分配权限：**全量替换**；只接受项目级权限点。 */
    private Object assign(ScriptContext ctx) {
        requireAdmin(ctx);
        long id = ctx.pathId("id");
        Map<String, Object> role = roleAdmin.codeById(id);
        if (role == null) {
            throw ApiException.notFound("项目角色不存在");
        }
        String code = (String) role.get("code");

        List<String> allowed = new ArrayList<>();
        Object raw = ctx.request.body().get("permissionCodes");
        if (raw instanceof List) {
            for (Object item : (List<?>) raw) {
                if (item == null) {
                    continue;
                }
                String permission = item.toString().trim();
                // 只收「项目级」权限点：平台级权限点上不了项目角色
                if (!permission.isEmpty() && registry.isProjectScoped(permission) && !allowed.contains(permission)) {
                    allowed.add(permission);
                }
            }
        }
        roleAdmin.deletePermissionsByRole(code);
        for (String permission : allowed) {
            roleAdmin.insertPermission(code, permission);
        }
        return ctx.ok(Map.of("roleCode", code, "permissionCodes", allowed));
    }

    /** 我在本项目的**额外**权限点（项目角色带来的、项目级的那些）。 */
    private Object myPermissions(ScriptContext ctx) {
        if (ctx.user == null) {
            throw ApiException.unauthorized();
        }
        String role = ctx.project == null ? null : (String) ctx.project.get("role");
        List<String> codes = new ArrayList<>();
        if (role != null && !com.bb_docs.hermitix.orbit.security.ProjectResolver.GUEST_ROLE.equals(role)) {
            List<String> fromDb = new ArrayList<>();
            for (Map<String, Object> row : ctx.db.list(
                    ctx.sql("kernel.projectRolePermission.byRole"),
                    Arrays.asList(role))) {
                String permission = (String) row.get("permissionCode");
                if (permission != null && registry.isProjectScoped(permission)) {
                    fromDb.add(permission);
                }
            }
            if (!fromDb.isEmpty()) {
                codes = fromDb;
            } else {
                // S-54（上游 P-47）：sys_project_role_permission 表空（DDL 不种内置角色权限）时，
                // 读侧回落到清单 roleGrants 推导的内置授权——老库立即生效，默认不散在代码。
                // 一旦管理员给该角色保存过权限（表有行），以表为准（可改可控）。
                List<String> builtin = registry.roleGrants().get(role);
                if (builtin != null) {
                    for (String permission : builtin) {
                        if (registry.isProjectScoped(permission)) {
                            codes.add(permission);
                        }
                    }
                }
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("role", role);
        result.put("permissions", codes);
        return ctx.ok(result);
    }

    private static void requireAdmin(ScriptContext ctx) {
        if (!TenancySupport.isAdmin(ctx)) {
            throw ApiException.forbidden("只有平台管理员可以维护项目角色");
        }
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.toString().trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static Integer toInt(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : null;
    }
}
