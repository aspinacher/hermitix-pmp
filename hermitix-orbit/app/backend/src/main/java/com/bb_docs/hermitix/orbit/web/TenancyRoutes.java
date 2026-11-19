package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工作空间的内核路由：**被测系统 / 项目**（成员与切换器见 {@link ProjectMemberRoutes}）。
 *
 * <p>工作空间 = 被测系统 + 项目 +（工作类型）。系统 1—N 项目；项目是数据隔离与授权的最小单元。
 * 项目级请求的「当前项目 / 工作类型」已由 {@link com.bb_docs.hermitix.orbit.security.ProjectResolver}
 * 在请求管线里解析进 `ctx.project` / `ctx.workType`，因此项目子资源直接读 `ctx.project`。</p>
 *
 * <p><b>授权</b>：读接口登录即可（可见性由解析器把关）；写接口要求「ADMIN 或该项目 MAINTAINER」。
 * 这些是**平台级**能力，因此归内核、且不引用任何插件声明的权限码（内核锚定角色判定）。</p>
 *
 * @author aspinacher
 * @since 2026-10-05
 */
public class TenancyRoutes {

    private final com.bb_docs.hermitix.orbit.plugin.PluginRegistry registry;
    private final com.bb_docs.hermitix.orbit.data.ProjectConfigStore projectConfigStore;
    private final com.bb_docs.hermitix.orbit.data.ScopedFileStores scopedFileStores;
    private final com.bb_docs.hermitix.orbit.data.ProjectIterationStore iterations;
    private final com.bb_docs.hermitix.orbit.data.ProjectMemberStore members;
    private final com.bb_docs.hermitix.orbit.data.ProjectRoleAdminStore roleAdmin;
    private final com.bb_docs.hermitix.orbit.data.SystemStore systems;
    private final com.bb_docs.hermitix.orbit.data.ProjectStore projects;

    public TenancyRoutes(com.bb_docs.hermitix.orbit.plugin.PluginRegistry registry,
                         com.bb_docs.hermitix.orbit.data.ProjectConfigStore projectConfigStore,
                         com.bb_docs.hermitix.orbit.data.ScopedFileStores scopedFileStores,
                         com.bb_docs.hermitix.orbit.data.ProjectIterationStore iterations,
                         com.bb_docs.hermitix.orbit.data.ProjectMemberStore members,
                         com.bb_docs.hermitix.orbit.data.ProjectRoleAdminStore roleAdmin,
                         com.bb_docs.hermitix.orbit.data.SystemStore systems,
                         com.bb_docs.hermitix.orbit.data.ProjectStore projects) {
        this.registry = registry;
        this.projectConfigStore = projectConfigStore;
        this.scopedFileStores = scopedFileStores;
        this.iterations = iterations;
        this.members = members;
        this.roleAdmin = roleAdmin;
        this.systems = systems;
        this.projects = projects;
    }

    public void register(Router router) {
        // 被测系统
        router.add("GET", "/api/v1/systems", ctx -> listSystems(ctx));
        router.add("POST", "/api/v1/systems", ctx -> createSystem(ctx));
        router.add("GET", "/api/v1/systems/{code}", ctx -> getSystem(ctx));
        router.add("PUT", "/api/v1/systems/{code}", ctx -> updateSystem(ctx));
        router.add("DELETE", "/api/v1/systems/{code}", ctx -> deleteSystem(ctx));

        // 项目
        router.add("GET", "/api/v1/projects", ctx -> listProjects(ctx));
        router.add("POST", "/api/v1/projects", ctx -> createProject(ctx));
        // 详情：可见性已由 ProjectResolver 校验，`ctx.project` 即结果
        router.add("GET", "/api/v1/projects/{slug}", ctx -> ctx.ok(ctx.project));
        router.add("PUT", "/api/v1/projects/{slug}", ctx -> updateProject(ctx));
        router.add("DELETE", "/api/v1/projects/{slug}", ctx -> deleteProject(ctx));

        // 项目成员 + 切换器 + 用户检索
        new ProjectMemberRoutes(members).register(router);
        // 项目角色（管理员维护）+ 「我在本项目的有效权限」
        new ProjectRoleRoutes(registry, roleAdmin, members).register(router);
        // 项目迭代（时间盒 / 版本）：列表 / 增删改
        new ProjectIterationRoutes(iterations).register(router);
        // 项目级对象存储：读生效值 / 写项目覆盖（空值 = 回落全局）
        new ProjectStorageRoutes(projectConfigStore, scopedFileStores).register(router);
    }

    // ---------- 被测系统 ----------

    /** 被测系统列表：**分页 + 关键词**（名称 / 标识），并为每个系统带上项目数。 */
    private Object listSystems(ScriptContext ctx) {
        List<Object> params = new ArrayList<>();
        String where = ctx.sql("kernel.system.where.base");
        String keyword = ctx.request.param("keyword");
        if (keyword != null && !keyword.isEmpty()) {
            where += ctx.sql("kernel.system.where.keyword");
            params.add("%" + keyword + "%");
            params.add("%" + keyword + "%");
        }
        Map<String, Object> page = ctx.db.page(
                ctx.sql("kernel.system.list.head") + where + ctx.sql("kernel.system.list.tail"),
                ctx.sql("kernel.system.count.head") + where,
                params, ctx.getPageNum(), ctx.getPageSize());
        return ctx.ok(page);
    }

    private Object getSystem(ScriptContext ctx) {
        return ctx.ok(requireSystem(ctx, ctx.request.pathVar("code")));
    }

    private Object createSystem(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString().trim();
        if (name == null || name.isEmpty()) {
            throw ApiException.invalid("系统名称不能为空");
        }
        String code = body.get("code") == null ? null : body.get("code").toString().trim();
        if (code == null || code.isEmpty()) {
            code = TenancySupport.slugify(name);
        }
        if (code.isEmpty()) {
            code = "sys" + System.currentTimeMillis();
        }
        if (!code.matches("[A-Za-z0-9]+(-[A-Za-z0-9]+)*")) {
            throw ApiException.invalid("系统标识只允许字母、数字与连字符");
        }
        if (systems.countByCode(code) > 0) {
            throw ApiException.conflict("系统标识已存在");
        }
        String now = ctx.now();
        long id = systems.insert(name, code, body.get("description"),
                ctx.user == null ? null : ctx.user.get("userId"), now);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("code", code);
        return ctx.ok(result);
    }

    private Object updateSystem(ScriptContext ctx) {
        Map<String, Object> system = requireSystem(ctx, ctx.request.pathVar("code"));
        if (!canManageSystem(ctx, system)) {
            throw ApiException.forbidden("只有系统创建者或平台管理员可以修改");
        }
        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString().trim();
        if (name == null || name.isEmpty()) {
            throw ApiException.invalid("系统名称不能为空");
        }
        // 标识允许修改，但要保持唯一
        String newCode = body.get("code") == null || body.get("code").toString().trim().isEmpty()
                ? (String) system.get("code") : body.get("code").toString().trim();
        if (!newCode.equals(system.get("code"))) {
            if (!newCode.matches("[A-Za-z0-9]+(-[A-Za-z0-9]+)*")) {
                throw ApiException.invalid("系统标识只允许字母、数字与连字符");
            }
            if (systems.countByCodeExcludingId(newCode, ((Number) system.get("id")).longValue()) > 0) {
                throw ApiException.conflict("系统标识已存在");
            }
        }
        systems.update(name, newCode, body.get("description"), ctx.now(), ((Number) system.get("id")).longValue());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", system.get("id"));
        result.put("code", newCode);
        return ctx.ok(result);
    }

    private Object deleteSystem(ScriptContext ctx) {
        Map<String, Object> system = requireSystem(ctx, ctx.request.pathVar("code"));
        if (!canManageSystem(ctx, system)) {
            throw ApiException.forbidden("只有系统创建者或平台管理员可以删除");
        }
        long id = ((Number) system.get("id")).longValue();
        if (systems.countProjects(id) > 0) {
            throw ApiException.business("该系统下还有项目，请先删除项目");
        }
        systems.delete(ctx.now(), id);
        return ctx.ok(Map.of("deleted", true));
    }

    // ---------- 项目 ----------

    private Object listProjects(ScriptContext ctx) {
        List<Object> params = new ArrayList<>();
        String where = visibleWhere(ctx, params);
        String keyword = ctx.request.param("keyword");
        if (keyword != null && !keyword.isEmpty()) {
            where += ctx.sql("kernel.project.where.keyword");
            // 与 where.keyword 的 4 个 `?` 对齐：项目名 / slug / 系统名 / 系统 code（S-48）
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
        String visibility = ctx.request.param("visibility");
        if (visibility != null && !visibility.isEmpty()) {
            where += ctx.sql("kernel.project.where.visibility");
            params.add(visibility);
        }
        Map<String, Object> page = ctx.db.page(
                ctx.sql("kernel.project.list.head") + where + ctx.sql("kernel.project.list.tail"),
                ctx.sql("kernel.project.count.head") + where,
                params, ctx.getPageNum(), ctx.getPageSize());
        TenancySupport.attachRoles(ctx, TenancySupport.asRowList(page.get("list")));
        return ctx.ok(page);
    }

    private Object createProject(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString().trim();
        if (name == null || name.isEmpty()) {
            throw ApiException.invalid("项目名称不能为空");
        }
        long systemId = resolveSystemId(ctx, body);

        String slug = body.get("slug") == null ? null : body.get("slug").toString().trim();
        if (slug == null || slug.isEmpty()) {
            slug = TenancySupport.slugify(name);
        }
        if (slug.isEmpty()) {
            slug = "p" + System.currentTimeMillis();
        }
        if (!slug.matches("[A-Za-z0-9]+(-[A-Za-z0-9]+)*")) {
            throw ApiException.invalid("项目标识只允许字母、数字与连字符");
        }
        if (projects.countBySlug(slug) > 0) {
            throw ApiException.conflict("项目标识已存在");
        }
        // 默认「成员可见」：不传 visibility 的新项目只对项目成员可见，避免默认全平台可见
        String visibility = body.get("visibility") == null || body.get("visibility").toString().trim().isEmpty()
                ? "PRIVATE" : body.get("visibility").toString().trim();
        if (!visibility.equals("PUBLIC") && !visibility.equals("PRIVATE")) {
            throw ApiException.invalid("可见性只能是 PUBLIC 或 PRIVATE");
        }

        String now = ctx.now();
        Object userId = ctx.user == null ? null : ctx.user.get("userId");
        long id = projects.insert(systemId, name, slug, body.get("description"), visibility, userId, now);
        // 创建者自动成为 MAINTAINER，成员列表与 memberCount 不为空
        if (userId instanceof Number creatorId) {
            members.insert(id, creatorId.longValue(), TenancySupport.MANAGE_ROLE, now);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("slug", slug);
        return ctx.ok(result);
    }

    private Object updateProject(ScriptContext ctx) {
        TenancySupport.requireProjectManage(ctx);
        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString().trim();
        if (name == null || name.isEmpty()) {
            throw ApiException.invalid("项目名称不能为空");
        }
        // 不传 visibility 即**保持原值**（不要因为省略就悄悄改成别的可见性）
        String bodyVisibility = body.get("visibility") == null ? null : body.get("visibility").toString().trim();
        String visibility = bodyVisibility == null || bodyVisibility.isEmpty()
                ? (String) ctx.project.get("visibility") : bodyVisibility;
        if (!visibility.equals("PUBLIC") && !visibility.equals("PRIVATE")) {
            throw ApiException.invalid("可见性只能是 PUBLIC 或 PRIVATE");
        }
        // 标识允许修改，但要保持唯一
        String bodySlug = body.get("slug") == null ? null : body.get("slug").toString().trim();
        String newSlug = bodySlug == null || bodySlug.isEmpty() ? (String) ctx.project.get("slug") : bodySlug;
        if (!newSlug.equals(ctx.project.get("slug"))) {
            if (!newSlug.matches("[A-Za-z0-9]+(-[A-Za-z0-9]+)*")) {
                throw ApiException.invalid("项目标识只允许字母、数字与连字符");
            }
            if (projects.countBySlugExcludingId(newSlug, ((Number) ctx.project.get("id")).longValue()) > 0) {
                throw ApiException.conflict("项目标识已存在");
            }
        }
        projects.update(name, newSlug, visibility, body.get("description"), ctx.now(),
                ((Number) ctx.project.get("id")).longValue());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", ctx.project.get("id"));
        result.put("slug", newSlug);
        return ctx.ok(result);
    }

    private Object deleteProject(ScriptContext ctx) {
        TenancySupport.requireProjectManage(ctx);
        long projectId = ((Number) ctx.project.get("id")).longValue();
        // 软删项目：项目一旦不可见，其下的业务数据即不可达（各插件查询都按 ctx.project.id 过滤）
        projects.delete(ctx.now(), projectId);
        members.deleteByProject(projectId);
        return ctx.ok(Map.of("deleted", true));
    }

    // ---------- 工具 ----------

    /** 项目可见性条件：ADMIN 不限；否则 PUBLIC ∪ 我是成员。参数追加到 params。 */
    private static String visibleWhere(ScriptContext ctx, List<Object> params) {
        if (TenancySupport.isAdmin(ctx)) {
            return ctx.sql("kernel.project.where.base");
        }
        params.add("PUBLIC");
        params.add(ctx.user.get("userId"));
        return ctx.sql("kernel.project.where.visible");
    }

    private static boolean canManageSystem(ScriptContext ctx, Map<String, Object> system) {
        if (TenancySupport.isAdmin(ctx)) {
            return true;
        }
        Object owner = system.get("ownerId");
        Object userId = ctx.user == null ? null : ctx.user.get("userId");
        return owner != null && userId != null
                && ((Number) owner).longValue() == ((Number) userId).longValue();
    }

    private Map<String, Object> requireSystem(ScriptContext ctx, String code) {
        Map<String, Object> row = systems.byCode(code);
        if (row == null) {
            throw ApiException.notFound("系统不存在：" + code);
        }
        return row;
    }

    /** 项目所属系统：优先 systemId，其次 systemCode。 */
    private long resolveSystemId(ScriptContext ctx, Map<String, Object> body) {
        long systemId = TenancySupport.asLong(body.get("systemId"));
        if (systemId > 0) {
            if (systems.countById(systemId) == 0) {
                throw ApiException.notFound("所属系统不存在");
            }
            return systemId;
        }
        String code = body.get("systemCode") == null ? null : body.get("systemCode").toString().trim();
        if (code != null && !code.isEmpty()) {
            return ((Number) requireSystem(ctx, code).get("id")).longValue();
        }
        throw ApiException.invalid("请选择所属被测系统");
    }
}
