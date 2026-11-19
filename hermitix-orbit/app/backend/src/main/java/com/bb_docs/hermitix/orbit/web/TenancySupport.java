package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.security.Authenticator;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 工作空间路由的公共工具：项目角色、权限判定、ID/标识解析、角色批量补齐。 */
final class TenancySupport {

    /** 项目角色的**默认**取值；老库（还没建 `sys_project_role`）退回它。 */
    static final List<String> DEFAULT_PROJECT_ROLES = List.of("MAINTAINER", "CONTRIBUTOR", "VIEWER");

    /** 「可管理项目」的角色码（内核语义：这个角色能改项目与管成员） */
    static final String MANAGE_ROLE = "MAINTAINER";

    private TenancySupport() {
    }

    /**
     * 当前生效的项目角色列表（读表 `sys_project_role`）。
     *
     * <p>早先这条配置存在基础配置字符串 `project.roles` 里，与系统角色各自为政；现在项目角色是**表**
     * （带权限点，见 {@code ProjectRoleRoutes}）。表缺失 / 为空时退回内核默认三项，避免老库直接不可用。</p>
     */
    static List<String> projectRoles(ScriptContext ctx) {
        List<String> codes = new ArrayList<>();
        try {
            for (Map<String, Object> row : ctx.db.list(
                    ctx.sql("kernel.projectRole.codes"))) {
                Object code = row.get("code");
                if (code != null) {
                    codes.add(code.toString());
                }
            }
        } catch (Exception ignored) {
            // 老库还没建表：退回默认，不改其一贯行为
        }
        return codes.isEmpty() ? DEFAULT_PROJECT_ROLES : codes;
    }

    static boolean isAdmin(ScriptContext ctx) {
        Object roles = ctx.user == null ? null : ctx.user.get("roles");
        return roles instanceof List && ((List<?>) roles).contains(Authenticator.ADMIN_ROLE);
    }

    /** 当前项目写权限：ADMIN 或该项目 MAINTAINER。 */
    static void requireProjectManage(ScriptContext ctx) {
        if (isAdmin(ctx)) {
            return;
        }
        if (ctx.project == null || !MANAGE_ROLE.equals(ctx.project.get("role"))) {
            throw ApiException.forbidden("只有项目维护者或平台管理员可以修改项目");
        }
    }

    static long asLong(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value == null) {
            return 0L;
        }
        try {
            return Long.parseLong(value.toString());
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }

    /** 由名称生成标识：小写、非字母数字转连字符、去掉首尾连字符。 */
    static String slugify(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> asRowList(Object value) {
        return value instanceof List ? (List<Map<String, Object>>) value : new ArrayList<>();
    }

    /** 给当前页项目批量补上「我的项目角色」，避免逐行查库（N+1）。 */
    static void attachRoles(ScriptContext ctx, List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        List<Object> ids = new ArrayList<>();
        StringBuilder marks = new StringBuilder();
        for (Map<String, Object> row : rows) {
            ids.add(((Number) row.get("id")).longValue());
            if (marks.length() > 0) {
                marks.append(',');
            }
            marks.append('?');
        }
        List<Object> params = new ArrayList<>();
        params.add(ctx.user.get("userId"));
        params.addAll(ids);
        Map<Long, String> roles = new LinkedHashMap<>();
        for (Map<String, Object> row : ctx.db.list(
                ctx.sql("kernel.projectMember.rolesIn.head") + marks + ctx.sql("kernel.projectMember.rolesIn.tail"), params)) {
            roles.put(((Number) row.get("project_id")).longValue(), (String) row.get("project_role"));
        }
        for (Map<String, Object> row : rows) {
            row.put("role", roles.get(((Number) row.get("id")).longValue()));
        }
    }
}
