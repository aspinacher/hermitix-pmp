package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 设计基线（LC-04，设计册 08）：把某评审对象在某次快照上冻结为基线。
 *
 * <p>路由：POST .../baselines（设基线）；GET .../baselines?targetType=&targetRef=（查询，最新在前）。
 * 边界（设计册 §六）：同一对象多基线并存，以最新为准（历史保留）；基线后改动引导跳 LC-06 变更提单。</p>
 */
public class BaselineHandler implements ApiHandler {

    private static final Set<String> TARGETS = Set.of("DOC", "DESIGN");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);

        if ("GET".equals(method)) {
            // 查询参数走 request.params（ServerRequest 无 query 字段，param() 是取值口）
            String targetType = upper(ctx.request.param("targetType"));
            String targetRef = ctx.request.param("targetRef");
            if (!TARGETS.contains(targetType) || targetRef == null || targetRef.isBlank()) {
                return ctx.error(1001, "缺少 targetType（DOC|DESIGN）或 targetRef");
            }
            return ctx.ok(ctx.db.list(ctx.sql("baseline.list"),
                    Arrays.asList(projectId, targetType, targetRef)));
        }
        if ("POST".equals(method)) {
            Map<String, Object> body = body(ctx);
            String targetType = upper(body.get("targetType"));
            if (!TARGETS.contains(targetType)) {
                return ctx.error(1001, "targetType 须为 DOC|DESIGN");
            }
            String targetRef = text(body.get("targetRef"));
            if (targetRef == null || targetRef.isBlank()) {
                return ctx.error(1001, "缺少 targetRef");
            }
            String baselineTag = text(body.get("baselineTag"));
            if (baselineTag == null || baselineTag.isBlank()) {
                return ctx.error(1001, "缺少 baselineTag（如 B1 / v1.0）");
            }
            // 幂等：同一（对象，tag）重复设基线照常返回现有清单（设计册 §六：多基线并存，历史保留）
            if (ctx.db.one(ctx.sql("baseline.exists"),
                    Arrays.asList(projectId, targetType, targetRef, baselineTag)) != null) {
                return ctx.ok(ctx.db.list(ctx.sql("baseline.list"),
                        Arrays.asList(projectId, targetType, targetRef)));
            }
            String now = ctx.now();
            ctx.db.insert(ctx.sql("baseline.insert"), Arrays.asList(
                    projectId, targetType, targetRef, baselineTag,
                    text(body.get("snapshotRef")),
                    ctx.user == null ? null : ctx.user.get("username"), now));
            return ctx.ok(ctx.db.list(ctx.sql("baseline.list"),
                    Arrays.asList(projectId, targetType, targetRef)));
        }
        return ctx.error(1001, "不支持的方法 " + method);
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
