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
 * 设计评审记录（LC-04，设计册 08）：评审登记 + 意见清单，按 method + 路径形状分派。
 *
 * <p>路由：GET/POST .../reviews（列表/登记）；POST .../reviews/{id}/opinions（批量覆盖意见）；
 * DELETE .../reviews/{id}。</p>
 *
 * <p>口径（设计册 §三边界）：**驳回（REJECT）必须附至少一条意见**——没意见的驳回等于「不许过又不说为什么」。</p>
 */
public class ReviewHandler implements ApiHandler {

    private static final Set<String> TARGETS = Set.of("DOC", "DESIGN");
    private static final Set<String> CONCLUSIONS = Set.of("PASS", "CONDITIONAL", "REJECT");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);
        String idRaw = ctx.request.pathVars == null ? null : ctx.request.pathVar("id");
        boolean hasId = idRaw != null && !idRaw.isBlank();
        boolean opinionsPath = ctx.request.path != null && ctx.request.path.endsWith("/opinions");

        if (!hasId) {
            if ("GET".equals(method)) {
                return ctx.ok(ctx.db.list(ctx.sql("lcReview.list"), List.of(projectId)));
            }
            if ("POST".equals(method)) {
                return register(ctx, projectId, body(ctx));
            }
            return ctx.error(1001, "不支持的方法 " + method);
        }
        long id = Long.parseLong(idRaw);
        Map<String, Object> review = ctx.db.one(ctx.sql("lcReview.get"), List.of(id, projectId));
        if (review == null) {
            return ctx.error(1004, "评审记录不存在");
        }
        if (opinionsPath) {
            if ("POST".equals(method)) {
                return replaceOpinions(ctx, id, body(ctx));
            }
            if ("GET".equals(method)) {
                return ctx.ok(ctx.db.list(ctx.sql("lcReview.opinion.list"), List.of(id)));
            }
            return ctx.error(1001, "不支持的方法 " + method);
        }
        if ("DELETE".equals(method)) {
            ctx.db.execute(ctx.sql("lcReview.opinion.deleteAll"), List.of(id));
            ctx.db.execute(ctx.sql("lcReview.delete"), Arrays.asList(id, projectId));
            return ctx.ok(Map.of("deleted", true));
        }
        return ctx.error(1001, "不支持的方法 " + method);
    }

    private Object register(ScriptContext ctx, long projectId, Map<String, Object> body) {
        String targetType = upper(body.get("targetType"));
        if (!TARGETS.contains(targetType)) {
            return ctx.error(1001, "targetType 须为 DOC|DESIGN");
        }
        String targetRef = text(body.get("targetRef"));
        if (targetRef == null || targetRef.isBlank()) {
            return ctx.error(1001, "缺少 targetRef（评审对象引用）");
        }
        String conclusion = upper(body.get("conclusion"));
        if (!CONCLUSIONS.contains(conclusion)) {
            return ctx.error(1001, "conclusion 须为 PASS|CONDITIONAL|REJECT");
        }
        List<?> opinions = opinionsOf(body);
        if ("REJECT".equals(conclusion) && opinions.isEmpty()) {
            return ctx.error(1001, "驳回必须附至少一条意见");
        }
        String now = ctx.now();
        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(targetType);
        params.add(targetRef);
        params.add(conclusion);
        params.add(text(body.get("participants")));
        params.add(text(body.get("reviewDate")) == null ? now.substring(0, 10) : text(body.get("reviewDate")));
        params.add(ctx.user == null ? null : ctx.user.get("username"));
        params.add(now);
        long id = ctx.db.insert(ctx.sql("lcReview.insert"), params);
        saveOpinions(ctx, id, opinions);
        return ctx.ok(withOpinions(ctx, ctx.db.one(ctx.sql("lcReview.get"), List.of(id, projectId))));
    }

    private Object replaceOpinions(ScriptContext ctx, long id, Map<String, Object> body) {
        List<?> opinions = opinionsOf(body);
        Map<String, Object> review = ctx.db.one(ctx.sql("lcReview.get"), List.of(id,
                ctx.requireProjectId()));
        if (review == null) {
            return ctx.error(1004, "评审记录不存在");
        }
        if ("REJECT".equals(String.valueOf(review.get("conclusion"))) && opinions.isEmpty()) {
            return ctx.error(1001, "驳回必须附至少一条意见");
        }
        ctx.db.execute(ctx.sql("lcReview.opinion.deleteAll"), List.of(id));
        saveOpinions(ctx, id, opinions);
        return ctx.ok(ctx.db.list(ctx.sql("lcReview.opinion.list"), List.of(id)));
    }

    private static void saveOpinions(ScriptContext ctx, long reviewId, List<?> opinions) {
        int sort = 0;
        for (Object item : opinions) {
            String text = item == null ? null : String.valueOf(item);
            if (text == null || text.isBlank()) {
                continue;
            }
            ctx.db.insert(ctx.sql("lcReview.opinion.insert"), Arrays.asList(reviewId, text, sort));
            sort++;
        }
    }

    private static List<?> opinionsOf(Map<String, Object> body) {
        Object raw = body.get("opinions");
        return raw instanceof List ? (List<?>) raw : List.of();
    }

    private static Object withOpinions(ScriptContext ctx, Map<String, Object> review) {
        Map<String, Object> out = new java.util.LinkedHashMap<>(review);
        out.put("opinions", ctx.db.list(ctx.sql("lcReview.opinion.list"),
                List.of(((Number) review.get("id")).longValue())));
        return out;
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
