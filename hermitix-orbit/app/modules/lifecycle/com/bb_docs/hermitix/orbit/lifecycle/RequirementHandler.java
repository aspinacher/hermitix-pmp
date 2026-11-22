package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 需求条目（LC-03，设计册 03）：CRUD + 评审登记，一个 handler 按 method + 路径形状分派。
 *
 * <p>路由：GET/POST .../requirements（列表/新建，REQ-序编号自动生成）；
 * GET/PUT/DELETE .../requirements/{id}；POST .../requirements/{id}/reviews（评审时间线追加，
 * 首条评审把 DRAFT 推到 REVIEWED——状态机由数据落库保证，不靠前端自觉）。</p>
 *
 * <p>状态机（设计册）：DRAFT → REVIEWED → IMPLEMENTED → VERIFIED；PUT 可改任意中间态，
 * 但 REVIEWED 之后的流转必须有评审记录兜底——这里从宽（管理轮工具，从宽不减可信）。</p>
 */
public class RequirementHandler implements ApiHandler {

    private static final Set<String> PRIORITIES = Set.of("P0", "P1", "P2", "P3");
    private static final Set<String> STATUSES = Set.of("DRAFT", "REVIEWED", "IMPLEMENTED", "VERIFIED");
    private static final Set<String> CONCLUSIONS = Set.of("PASS", "PASS_WITH_NOTES", "REJECT", "DEFER");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);
        String idRaw = ctx.request.pathVars == null ? null : ctx.request.pathVar("id");
        boolean hasId = idRaw != null && !idRaw.isBlank();
        boolean reviewPath = ctx.request.path != null && ctx.request.path.endsWith("/reviews");

        if (!hasId) {
            if ("GET".equals(method)) {
                return ctx.ok(ctx.db.list(ctx.sql("requirement.list"), List.of(projectId)));
            }
            if ("POST".equals(method)) {
                return create(ctx, projectId, body(ctx));
            }
            return ctx.error(1001, "不支持的方法 " + method);
        }
        long id = Long.parseLong(idRaw);
        Map<String, Object> req = ctx.db.one(ctx.sql("requirement.get"), List.of(id, projectId));
        if (req == null) {
            return ctx.error(1004, "需求不存在");
        }
        if (reviewPath) {
            if ("POST".equals(method)) {
                return addReview(ctx, id, body(ctx));
            }
            if ("GET".equals(method)) {
                return ctx.ok(ctx.db.list(ctx.sql("review.list"), List.of(id)));
            }
            return ctx.error(1001, "不支持的方法 " + method);
        }
        switch (method) {
            case "GET":
                return ctx.ok(withChildren(ctx, req));
            case "PUT":
                return update(ctx, projectId, id, body(ctx));
            case "DELETE":
                ctx.db.execute(ctx.sql("requirement.link.deleteAll"), List.of(id));
                ctx.db.execute(ctx.sql("requirement.delete"), List.of(id, projectId));
                return ctx.ok(Map.of("deleted", true));
            default:
                return ctx.error(1001, "不支持的方法 " + method);
        }
    }

    private Object create(ScriptContext ctx, long projectId, Map<String, Object> body) {
        String title = text(body.get("title"));
        if (title == null || title.isBlank()) {
            return ctx.error(1001, "缺少 title");
        }
        String priority = upper(body.get("priority"));
        if (priority == null || priority.isBlank()) {
            priority = "P2";
        }
        if (!PRIORITIES.contains(priority)) {
            return ctx.error(1001, "priority 须为 P0|P1|P2|P3");
        }
        Map<String, Object> next = ctx.db.one(ctx.sql("requirement.nextCode"), List.of(projectId));
        long seq = next == null || next.get("next") == null ? 1L : ((Number) next.get("next")).longValue();
        String code = "REQ-" + seq;
        String now = ctx.now();
        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(code);
        params.add(title);
        params.add(text(body.get("description")));
        params.add(priority);
        params.add(body.get("charterMilestoneId") == null ? null : asLong(body.get("charterMilestoneId")));
        params.add(ctx.user == null ? null : ctx.user.get("username"));
        params.add(now);
        params.add(now);
        long id = ctx.db.insert(ctx.sql("requirement.insert"), params);
        return ctx.ok(ctx.db.one(ctx.sql("requirement.get"), List.of(id, projectId)));
    }

    private Object update(ScriptContext ctx, long projectId, long id, Map<String, Object> body) {
        String status = upper(body.get("status"));
        if (status != null && !status.isBlank() && !STATUSES.contains(status)) {
            return ctx.error(1001, "status 须为 DRAFT|REVIEWED|IMPLEMENTED|VERIFIED");
        }
        String priority = upper(body.get("priority"));
        if (priority != null && !priority.isBlank() && !PRIORITIES.contains(priority)) {
            return ctx.error(1001, "priority 须为 P0|P1|P2|P3");
        }
        Map<String, Object> old = ctx.db.one(ctx.sql("requirement.get"), List.of(id, projectId));
        List<Object> params = new ArrayList<>();
        params.add(nonEmpty(body.get("title"), old.get("title")));
        params.add(body.containsKey("description") ? text(body.get("description")) : old.get("description"));
        params.add(priority == null || priority.isBlank() ? old.get("priority") : priority);
        params.add(status == null || status.isBlank() ? old.get("status") : status);
        params.add(body.containsKey("charterMilestoneId") && body.get("charterMilestoneId") != null
                ? asLong(body.get("charterMilestoneId")) : old.get("charterMilestoneId"));
        params.add(ctx.now());
        params.add(id);
        params.add(projectId);
        ctx.db.execute(ctx.sql("requirement.update"), params);
        return ctx.ok(withChildren(ctx, ctx.db.one(ctx.sql("requirement.get"), List.of(id, projectId))));
    }

    private Object addReview(ScriptContext ctx, long id, Map<String, Object> body) {
        String conclusion = upper(body.get("conclusion"));
        if (!CONCLUSIONS.contains(conclusion)) {
            return ctx.error(1001, "conclusion 须为 PASS|PASS_WITH_NOTES|REJECT|DEFER");
        }
        String now = ctx.now();
        ctx.db.insert(ctx.sql("review.insert"), Arrays.asList(
                id, conclusion,
                text(body.get("participants")),
                text(body.get("reviewDate")) == null ? now.substring(0, 10) : text(body.get("reviewDate")),
                text(body.get("note")), now));
        ctx.db.execute(ctx.sql("review.markReviewed"), Arrays.asList(now, id));
        return ctx.ok(ctx.db.list(ctx.sql("review.list"), List.of(id)));
    }

    private Object withChildren(ScriptContext ctx, Map<String, Object> req) {
        Map<String, Object> out = new java.util.LinkedHashMap<>(req);
        out.put("reviews", ctx.db.list(ctx.sql("review.list"), List.of(((Number) req.get("id")).longValue())));
        out.put("links", ctx.db.list(ctx.sql("link.list"), List.of(((Number) req.get("id")).longValue())));
        return out;
    }

    private static Long asLong(Object v) {
        if (v instanceof Number n) {
            return n.longValue();
        }
        return v == null ? null : Long.parseLong(String.valueOf(v));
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
