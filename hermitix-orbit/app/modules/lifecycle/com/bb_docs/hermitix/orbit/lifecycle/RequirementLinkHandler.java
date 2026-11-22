package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 需求追溯链（LC-03 实施修正）：需求 ↔ 用例/缺陷/里程碑 的关联登记。
 *
 * <p>设计册原案「RTM 不建表、聚合各域既有数据」在实施时修正：test_case/defect 均无需求字段，
 * 跨域表不加字段（插件隔离）——追溯链用本域自持 lc_requirement_link，RTM 聚合从这读。</p>
 *
 * <p>路由：GET .../requirements/{id}/links；POST（body: targetType/targetId）；
 * DELETE .../links/{linkId}。targetType ∈ CASE|DEFECT|MILESTONE。</p>
 */
public class RequirementLinkHandler implements ApiHandler {

    private static final Set<String> TYPES = Set.of("CASE", "DEFECT", "MILESTONE");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);
        long requirementId = Long.parseLong(ctx.request.pathVar("id"));
        Map<String, Object> req = ctx.db.one(ctx.sql("requirement.get"), List.of(requirementId, projectId));
        if (req == null) {
            return ctx.error(1004, "需求不存在");
        }
        String linkIdRaw = ctx.request.pathVars == null ? null : ctx.request.pathVar("linkId");
        boolean hasLinkId = linkIdRaw != null && !linkIdRaw.isBlank();

        if ("GET".equals(method)) {
            return ctx.ok(ctx.db.list(ctx.sql("link.list"), List.of(requirementId)));
        }
        if ("POST".equals(method)) {
            Map<String, Object> body = ctx.request.body();
            String type = upper(body == null ? null : body.get("targetType"));
            if (!TYPES.contains(type)) {
                return ctx.error(1001, "targetType 须为 CASE|DEFECT|MILESTONE");
            }
            Object rawId = body == null ? null : body.get("targetId");
            if (!(rawId instanceof Number)) {
                return ctx.error(1001, "缺少 targetId（数字）");
            }
            ctx.db.insert(ctx.sql("link.insert"), Arrays.asList(
                    requirementId, type, ((Number) rawId).longValue(), ctx.now()));
            return ctx.ok(ctx.db.list(ctx.sql("link.list"), List.of(requirementId)));
        }
        if ("DELETE".equals(method)) {
            if (!hasLinkId) {
                return ctx.error(1001, "缺少 linkId");
            }
            ctx.db.execute(ctx.sql("link.delete"), Arrays.asList(Long.parseLong(linkIdRaw), requirementId));
            return ctx.ok(Map.of("deleted", true));
        }
        return ctx.error(1001, "不支持的方法 " + method);
    }

    private static String upper(Object v) {
        return v == null ? null : String.valueOf(v).trim().toUpperCase(Locale.ROOT);
    }
}
