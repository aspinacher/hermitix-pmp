package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.data.ProjectIterationStore;
import com.bb_docs.hermitix.orbit.data.ProjectIterationStore;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.List;
import java.util.Map;

/**
 * 项目**迭代**的内核路由：列表 / 新建 / 编辑 / 删除（`/api/v1/projects/{slug}/iterations…`）。
 *
 * <p>迭代是**项目级**的时间盒（也叫版本 / Sprint）——项目下可建多个，资源（计划 / 记录 / 报告 / 缺陷）
 * 可归属某个迭代，从而「按迭代看」与「迭代内互不干扰」。项目由 {@link com.bb_docs.hermitix.orbit.security.ProjectResolver}
 * 从 `{slug}` 解析进 `ctx.project`；**写接口要求 ADMIN 或该项目 MAINTAINER**。</p>
 */
public class ProjectIterationRoutes {

    private final ProjectIterationStore iterations;

    public ProjectIterationRoutes(ProjectIterationStore iterations) {
        this.iterations = iterations;
    }

    private static final List<String> STATUSES = List.of("PLANNED", "ACTIVE", "DONE", "CANCELLED");

    public void register(Router router) {
        router.add("GET", "/api/v1/projects/{slug}/iterations", this::list);
        router.add("POST", "/api/v1/projects/{slug}/iterations", this::create);
        router.add("PUT", "/api/v1/projects/{slug}/iterations/{id}", this::update);
        router.add("DELETE", "/api/v1/projects/{slug}/iterations/{id}", this::remove);
    }

    private Object list(ScriptContext ctx) {
        return ctx.ok(iterations.listByProject(projectId(ctx)));
    }

    private Object create(ScriptContext ctx) {
        TenancySupport.requireProjectManage(ctx);
        Map<String, Object> body = ctx.request.body();
        String name = text(body.get("name"));
        if (name == null) {
            throw ApiException.invalid("迭代名称不能为空");
        }
        String status = text(body.get("status"));
        if (status == null || !STATUSES.contains(status)) {
            status = "PLANNED";
        }
        String now = ctx.now();
        long id = iterations.insert(projectId(ctx), name, text(body.get("code")), text(body.get("goal")),
                text(body.get("startDate")), text(body.get("endDate")), status, now);
        return ctx.ok(Map.of("id", id));
    }

    private Object update(ScriptContext ctx) {
        TenancySupport.requireProjectManage(ctx);
        long pid = projectId(ctx);
        Long id = iterationId(ctx);
        Map<String, Object> existing = iterations.idStatus(id, pid);
        if (existing == null) {
            throw ApiException.notFound("迭代不存在");
        }
        Map<String, Object> body = ctx.request.body();
        String name = text(body.get("name"));
        if (name == null) {
            throw ApiException.invalid("迭代名称不能为空");
        }
        String status = text(body.get("status"));
        if (status == null || !STATUSES.contains(status)) {
            status = existing.get("status") == null ? "PLANNED" : existing.get("status").toString();
        }
        iterations.update(id, name, text(body.get("code")), text(body.get("goal")), text(body.get("startDate")),
                text(body.get("endDate")), status, ctx.now());
        return ctx.ok(Map.of("id", id, "status", status));
    }

    private Object remove(ScriptContext ctx) {
        TenancySupport.requireProjectManage(ctx);
        Long id = iterationId(ctx);
        iterations.softDelete(id, projectId(ctx), ctx.now());
        return ctx.ok(Map.of("deleted", true));
    }

    private static long projectId(ScriptContext ctx) {
        if (ctx.project == null) {
            throw ApiException.unauthorized();
        }
        return ((Number) ctx.project.get("id")).longValue();
    }

    private static Long iterationId(ScriptContext ctx) {
        Long id = TenancySupport.asLong(ctx.request.pathVar("id"));
        if (id == null) {
            throw ApiException.invalid("迭代不存在");
        }
        return id;
    }

    private static String text(Object value) {
        return value == null || value.toString().trim().isEmpty() ? null : value.toString().trim();
    }
}
