package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 迭代（Sprint，LC-05，设计册 06）：迭代定义 CRUD——一个 handler 按 method 分派。
 *
 * <p>路由（module.json）：GET/POST .../sprints（列表/新建，新建默认 PLANNED）；
 * GET/PUT .../sprints/{id}（详情/改状态与字段）。</p>
 *
 * <p>状态枚举（设计册 §四）：PLANNED|ACTIVE|CLOSED；PUT 显式传 status 时校验，
 * 非法值回 1001（参数校验失败）。</p>
 */
public class SprintHandler implements ApiHandler {

    private static final Set<String> STATUSES = Set.of("PLANNED", "ACTIVE", "CLOSED");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);
        String idRaw = ctx.request.pathVars == null ? null : ctx.request.pathVar("id");
        boolean hasId = idRaw != null && !idRaw.isBlank();
        if (!hasId) {
            if ("GET".equals(method)) {
                return ctx.ok(ctx.db.list(ctx.sql("sprint.list"), List.of(projectId)));
            }
            if ("POST".equals(method)) {
                return create(ctx, projectId, body(ctx));
            }
            return ctx.error(1001, "不支持的方法 " + method);
        }
        long id = Long.parseLong(idRaw);
        Map<String, Object> sprint = ctx.db.one(ctx.sql("sprint.get"), List.of(id, projectId));
        if (sprint == null) {
            return ctx.error(1004, "迭代不存在");
        }
        if ("GET".equals(method)) {
            return ctx.ok(sprint);
        }
        if ("PUT".equals(method)) {
            return update(ctx, projectId, id, sprint, body(ctx));
        }
        return ctx.error(1001, "不支持的方法 " + method);
    }

    private Object create(ScriptContext ctx, long projectId, Map<String, Object> body) {
        String name = text(body.get("name"));
        if (name == null || name.isBlank()) {
            return ctx.error(1001, "缺少 name");
        }
        // 新建默认 PLANNED（设计册 §五）：不传或传空都落到默认；显式传值必须合法
        String status = upper(body.get("status"));
        if (status == null || status.isBlank()) {
            status = "PLANNED";
        }
        if (!STATUSES.contains(status)) {
            return ctx.error(1001, "status 须为 PLANNED|ACTIVE|CLOSED");
        }
        String now = ctx.now();
        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(name);
        params.add(text(body.get("startDate")));
        params.add(text(body.get("endDate")));
        params.add(text(body.get("goalText")));
        params.add(status);
        params.add(now);
        params.add(now);
        long id = ctx.db.insert(ctx.sql("sprint.insert"), params);
        return ctx.ok(ctx.db.one(ctx.sql("sprint.get"), List.of(id, projectId)));
    }

    private Object update(ScriptContext ctx, long projectId, long id,
                          Map<String, Object> old, Map<String, Object> body) {
        String status = upper(body.get("status"));
        if (status != null && !status.isBlank() && !STATUSES.contains(status)) {
            return ctx.error(1001, "status 须为 PLANNED|ACTIVE|CLOSED");
        }
        List<Object> params = new ArrayList<>();
        params.add(nonEmpty(body.get("name"), old.get("name")));
        params.add(body.containsKey("startDate") ? text(body.get("startDate")) : old.get("startDate"));
        params.add(body.containsKey("endDate") ? text(body.get("endDate")) : old.get("endDate"));
        params.add(body.containsKey("goalText") ? text(body.get("goalText")) : old.get("goalText"));
        params.add(status == null || status.isBlank() ? old.get("status") : status);
        params.add(ctx.now());
        params.add(id);
        params.add(projectId);
        ctx.db.execute(ctx.sql("sprint.update"), params);
        return ctx.ok(ctx.db.one(ctx.sql("sprint.get"), List.of(id, projectId)));
    }

    private static Object nonEmpty(Object v, Object fallback) {
        return v == null || String.valueOf(v).isBlank() ? fallback : v;
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static String upper(Object v) {
        return v == null ? null : String.valueOf(v).trim().toUpperCase(Locale.ROOT);
    }

    private static Map<String, Object> body(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        return body == null ? Map.of() : body;
    }
}
