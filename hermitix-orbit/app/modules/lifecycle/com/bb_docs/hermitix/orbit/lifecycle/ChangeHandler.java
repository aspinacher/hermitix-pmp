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
 * 变更登记（LC-06，设计册 07）：变更申请 + 批/拒评审，一个 handler 按 method + 路径形状分派。
 *
 * <p>路由（module.json）：GET/POST .../changes（列表/登记，CHG-序编号自动生成）、
 * GET/PUT .../changes/{id}（详情/评审）。</p>
 *
 * <p>口径（设计册 §六边界）：变更被拒后不可复活，需新提一条——PUT 只允许改
 * conclusion（APPROVED|REJECTED）与 reviewer，且**当前必须 PENDING 才能流转**；
 * SQL 层 change.update 另有 {@code and conclusion = 'PENDING'} 兜底（并发下也拒），
 * handler 先查给友好报错（1001「变更已评审，不可再改」）。</p>
 */
public class ChangeHandler implements ApiHandler {

    private static final Set<String> CONCLUSIONS = Set.of("APPROVED", "REJECTED");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);
        String idRaw = ctx.request.pathVars == null ? null : ctx.request.pathVar("id");
        boolean hasId = idRaw != null && !idRaw.isBlank();

        if (!hasId) {
            if ("GET".equals(method)) {
                return ctx.ok(ctx.db.list(ctx.sql("change.list"), List.of(projectId)));
            }
            if ("POST".equals(method)) {
                return create(ctx, projectId, body(ctx));
            }
            return ctx.error(1001, "不支持的方法 " + method);
        }
        long id = Long.parseLong(idRaw);
        Map<String, Object> change = ctx.db.one(ctx.sql("change.get"), List.of(id, projectId));
        if (change == null) {
            return ctx.error(1004, "变更不存在");
        }
        if ("GET".equals(method)) {
            return ctx.ok(change);
        }
        if ("PUT".equals(method)) {
            return review(ctx, projectId, id, body(ctx), change);
        }
        return ctx.error(1001, "不支持的方法 " + method);
    }

    private Object create(ScriptContext ctx, long projectId, Map<String, Object> body) {
        String content = text(body.get("content"));
        if (content == null || content.isBlank()) {
            return ctx.error(1001, "缺少 content");
        }
        Map<String, Object> next = ctx.db.one(ctx.sql("change.nextCode"), List.of(projectId));
        long seq = next == null || next.get("next") == null ? 1L : ((Number) next.get("next")).longValue();
        String code = "CHG-" + seq;
        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(code);
        params.add(content);
        params.add(text(body.get("impactText")));
        // reviewer 评审时才填；ref_requirement_id 可空透传
        params.add(text(body.get("reviewer")));
        params.add(body.get("refRequirementId") == null ? null : asLong(body.get("refRequirementId")));
        params.add(ctx.now());
        long id = ctx.db.insert(ctx.sql("change.insert"), params);
        return ctx.ok(ctx.db.one(ctx.sql("change.get"), List.of(id, projectId)));
    }

    private Object review(ScriptContext ctx, long projectId, long id,
                          Map<String, Object> body, Map<String, Object> old) {
        String conclusion = upper(body.get("conclusion"));
        if (conclusion == null || conclusion.isBlank()) {
            return ctx.error(1001, "缺少 conclusion");
        }
        if (!CONCLUSIONS.contains(conclusion)) {
            return ctx.error(1001, "conclusion 须为 APPROVED|REJECTED");
        }
        // 设计册 §六边界：已评审（APPROVED/REJECTED）不可再改——拒绝后不可复活，批准后不可翻案
        if (!"PENDING".equals(String.valueOf(old.get("conclusion")))) {
            return ctx.error(1001, "变更已评审，不可再改");
        }
        ctx.db.execute(ctx.sql("change.update"), Arrays.asList(
                conclusion,
                text(body.get("reviewer")),
                id, projectId));
        return ctx.ok(ctx.db.one(ctx.sql("change.get"), List.of(id, projectId)));
    }

    private static Long asLong(Object v) {
        if (v instanceof Number n) {
            return n.longValue();
        }
        return Long.parseLong(String.valueOf(v));
    }

    private static Map<String, Object> body(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        return body == null ? Map.of() : body;
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static String upper(Object v) {
        return v == null ? null : String.valueOf(v).trim().toUpperCase(Locale.ROOT);
    }
}
