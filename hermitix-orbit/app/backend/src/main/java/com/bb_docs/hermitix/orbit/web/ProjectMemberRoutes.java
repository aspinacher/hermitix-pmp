package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 项目**成员**与切换器数据源（工作空间内核路由的一部分，从 {@link TenancyRoutes} 拆出以控文件长度）。 */
class ProjectMemberRoutes {

    private final com.bb_docs.hermitix.orbit.data.ProjectMemberStore members;

    ProjectMemberRoutes(com.bb_docs.hermitix.orbit.data.ProjectMemberStore members) {
        this.members = members;
    }

    void register(Router router) {
        router.add("GET", "/api/v1/projects/{slug}/members", ctx -> listMembers(ctx));
        router.add("POST", "/api/v1/projects/{slug}/members", ctx -> addMember(ctx));
        router.add("PUT", "/api/v1/projects/{slug}/members/{userId}", ctx -> updateMember(ctx));
        router.add("DELETE", "/api/v1/projects/{slug}/members/{userId}", ctx -> removeMember(ctx));
        // 切换器数据源：当前用户可切换的项目（含所属系统与我的角色）
        router.add("GET", "/api/v1/me/projects", ctx -> myProjects(ctx));
        // 用户检索（登录即可）：用于「添加项目成员」时按用户名挑人，只回 id/用户名/昵称
        router.add("GET", "/api/v1/users/options", ctx -> userOptions(ctx));
    }

    private Object listMembers(ScriptContext ctx) {
        return ctx.ok(members.list(((Number) ctx.project.get("id")).longValue()));
    }

    private Object addMember(ScriptContext ctx) {
        TenancySupport.requireProjectManage(ctx);
        Map<String, Object> body = ctx.request.body();
        long userId = TenancySupport.asLong(body.get("userId"));
        if (userId <= 0) {
            throw ApiException.invalid("用户 ID 不合法");
        }
        String bodyRole = body.get("projectRole") == null ? null : body.get("projectRole").toString().trim();
        String role = bodyRole == null || bodyRole.isEmpty()
                ? TenancySupport.projectRoles(ctx).get(0) : bodyRole;
        if (!TenancySupport.projectRoles(ctx).contains(role)) {
            throw ApiException.invalid("项目角色不合法");
        }
        if (new com.bb_docs.hermitix.orbit.data.UserStore(ctx.db.database()).countById(userId) == 0) {
            throw ApiException.notFound("用户不存在");
        }
        if (members.count(((Number) ctx.project.get("id")).longValue(), userId) > 0) {
            throw ApiException.conflict("该用户已是项目成员");
        }
        members.insert(((Number) ctx.project.get("id")).longValue(), userId, role, ctx.now());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("userId", userId);
        result.put("projectRole", role);
        return ctx.ok(result);
    }

    /**
     * 修改**已有成员**的项目角色（不必先移除再加）。角色必须在项目角色清单里；
     * 需要「管理该项目」的权限（平台管理员或项目维护者）。
     *
     * @param ctx 请求上下文：路径里带项目 slug 与成员 userId，正文带 {@code projectRole}
     * @return {@code {userId, projectRole}}；成员不存在时抛 404
     */
    private Object updateMember(ScriptContext ctx) {
        TenancySupport.requireProjectManage(ctx);
        long userId = ctx.pathId("userId");
        Map<String, Object> body = ctx.request.body();
        String role = body.get("projectRole") == null ? null : body.get("projectRole").toString().trim();
        if (role == null || role.isEmpty() || !TenancySupport.projectRoles(ctx).contains(role)) {
            throw ApiException.invalid("项目角色不合法");
        }
        int changed = members.updateRole(role, ((Number) ctx.project.get("id")).longValue(), userId);
        if (changed == 0) {
            throw ApiException.notFound("成员不存在");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("userId", userId);
        result.put("projectRole", role);
        return ctx.ok(result);
    }

    private Object removeMember(ScriptContext ctx) {
        TenancySupport.requireProjectManage(ctx);
        long userId = ctx.pathId("userId");
        Object ownerId = ctx.project.get("ownerId");
        if (ownerId != null && ((Number) ownerId).longValue() == userId) {
            throw ApiException.business("不能移除项目创建者");
        }
        int changed = members.delete(((Number) ctx.project.get("id")).longValue(), userId);
        if (changed == 0) {
            throw ApiException.notFound("成员不存在");
        }
        return ctx.ok(Map.of("deleted", true));
    }

    /**
     * 当前用户可切换的项目：ADMIN 全部；否则 PUBLIC ∪ 我是成员。
     * 分页 + 关键词（项目名 / slug / **系统名 / 系统 code**）+ 按系统、**状态**过滤 + **排序**（S-48）。
     */
    Object myProjects(ScriptContext ctx) {
        List<Object> params = new ArrayList<>();
        String where = TenancySupport.isAdmin(ctx) ? ctx.sql("kernel.project.where.base")
                : ctx.sql("kernel.project.where.visible");
        if (!TenancySupport.isAdmin(ctx)) {
            params.add("PUBLIC");
            params.add(ctx.user.get("userId"));
        }
        String keyword = ctx.request.param("keyword");
        if (keyword != null && !keyword.isEmpty()) {
            where += ctx.sql("kernel.project.where.keyword");
            // 四路匹配：项目名 / slug / 系统名 / 系统 code。**四个参数顺序须与 where.keyword 里的 4 个 `?` 一致**。
            String like = "%" + keyword + "%";
            params.add(like);
            params.add(like);
            params.add(like);
            params.add(like);
        }
        int systemId = ctx.request.intParam("systemId", 0);
        if (systemId > 0) {
            where += ctx.sql("kernel.project.where.systemId");
            params.add(systemId);
        }
        String status = ctx.request.param("status");
        if (status != null && !status.isEmpty()) {
            where += ctx.sql("kernel.project.where.status");
            params.add(status);
        }
        Map<String, Object> page = ctx.db.page(
                ctx.sql("kernel.project.mine.head") + where + sortTail(ctx),
                ctx.sql("kernel.project.count.head") + where,
                params, ctx.getPageNum(), ctx.getPageSize());
        TenancySupport.attachRoles(ctx, TenancySupport.asRowList(page.get("list")));
        return ctx.ok(page);
    }

    /**
     * 排序片段（S-48）：`sort` 只作**白名单键**映射到固定 SQL——绝不把用户原文拼进 `order by`
     * （那是注入口子）。认 `name` / `created` / `updated`（大小写不敏感）；其余含缺省一律回落
     * 默认「按系统、再按项目」——保证不传 `sort` 时行为与从前**逐字一致**。
     */
    private static String sortTail(ScriptContext ctx) {
        String sort = ctx.request.param("sort");
        String key = sort == null ? "" : sort.trim().toLowerCase(Locale.ROOT);
        return switch (key) {
            case "name" -> ctx.sql("kernel.project.sort.name");
            case "created", "createdat" -> ctx.sql("kernel.project.sort.created");
            case "updated", "updatedat" -> ctx.sql("kernel.project.sort.updated");
            default -> ctx.sql("kernel.project.mine.tail");
        };
    }

    /** 用户检索（登录即可）：按用户名 / 昵称模糊匹配，最多 20 条（不含邮箱/手机等敏感信息）。 */
    private Object userOptions(ScriptContext ctx) {
        String keyword = ctx.request.param("keyword");
        List<Object> params = new ArrayList<>();
        String where = ctx.sql("kernel.user.where.enabled");
        if (keyword != null && !keyword.isEmpty()) {
            where += ctx.sql("kernel.user.where.keyword");
            params.add("%" + keyword + "%");
            params.add("%" + keyword + "%");
        }
        return ctx.ok(ctx.db.list(
                ctx.sql("kernel.user.options.head") + where + ctx.sql("kernel.user.options.tail"), params));
    }
}
