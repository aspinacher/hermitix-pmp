package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 风险登记（LC-06，设计册 07）：登记 + 三态流转，一个 handler 按 method + 路径形状分派。
 *
 * <p>路由（module.json）：GET/POST .../risks（列表/登记）、PUT .../risks/{id}（状态流转）。</p>
 *
 * <p>口径（设计册）：等级 HIGH|MID|LOW（缺省 MID），状态 OPEN|TRACKING|CLOSED（登记即 OPEN）；
 * §三边界——流转到 CLOSED 时关闭说明必填，风险闭环必须有审计锚点，缺失拒绝（1001）。</p>
 */
public class RiskHandler implements ApiHandler {

    private static final Set<String> LEVELS = Set.of("HIGH", "MID", "LOW");
    private static final Set<String> STATUSES = Set.of("OPEN", "TRACKING", "CLOSED");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);
        String idRaw = ctx.request.pathVars == null ? null : ctx.request.pathVar("id");
        boolean hasId = idRaw != null && !idRaw.isBlank();

        if (!hasId) {
            if ("GET".equals(method)) {
                return ctx.ok(ctx.db.list(ctx.sql("risk.list"), List.of(projectId)));
            }
            if ("POST".equals(method)) {
                return create(ctx, projectId, body(ctx));
            }
            return ctx.error(1001, "不支持的方法 " + method);
        }
        long id = Long.parseLong(idRaw);
        Map<String, Object> risk = ctx.db.one(ctx.sql("risk.get"), List.of(id, projectId));
        if (risk == null) {
            return ctx.error(1004, "风险不存在");
        }
        if ("GET".equals(method)) {
            return ctx.ok(risk);
        }
        if ("PUT".equals(method)) {
            return update(ctx, projectId, id, body(ctx), risk);
        }
        return ctx.error(1001, "不支持的方法 " + method);
    }

    private Object create(ScriptContext ctx, long projectId, Map<String, Object> body) {
        String description = text(body.get("description"));
        if (description == null || description.isBlank()) {
            return ctx.error(1001, "缺少 description");
        }
        String level = upper(body.get("level"));
        if (level == null || level.isBlank()) {
            level = "MID";
        }
        if (!LEVELS.contains(level)) {
            return ctx.error(1001, "level 须为 HIGH|MID|LOW");
        }
        String now = ctx.now();
        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(description);
        params.add(level);
        params.add(text(body.get("mitigation")));
        params.add(ctx.user == null ? null : ctx.user.get("username"));
        params.add(now);
        params.add(now);
        long id = ctx.db.insert(ctx.sql("risk.insert"), params);
        return ctx.ok(ctx.db.one(ctx.sql("risk.get"), List.of(id, projectId)));
    }

    private Object update(ScriptContext ctx, long projectId, long id, Map<String, Object> body, Map<String, Object> old) {
        String level = upper(body.get("level"));
        if (level != null && !level.isBlank() && !LEVELS.contains(level)) {
            return ctx.error(1001, "level 须为 HIGH|MID|LOW");
        }
        String status = upper(body.get("status"));
        if (status == null || status.isBlank()) {
            status = String.valueOf(old.get("status"));
        }
        if (!STATUSES.contains(status)) {
            return ctx.error(1001, "status 须为 OPEN|TRACKING|CLOSED");
        }
        String closeNote = text(body.get("closeNote"));
        // 设计册 §三边界：CLOSED 必须有关闭说明——body 没带就看库里已有的（幂等再保存不打回）
        if ("CLOSED".equals(status)
                && (closeNote == null || closeNote.isBlank())
                && isBlank(old.get("closeNote"))) {
            return ctx.error(1001, "关闭风险须填写 closeNote（关闭说明）");
        }
        List<Object> params = new ArrayList<>();
        params.add(level == null || level.isBlank() ? old.get("level") : level);
        params.add(status);
        params.add(body.containsKey("mitigation") ? text(body.get("mitigation")) : old.get("mitigation"));
        params.add(closeNote != null ? closeNote : old.get("closeNote"));
        params.add(ctx.now());
        params.add(id);
        params.add(projectId);
        ctx.db.execute(ctx.sql("risk.update"), params);
        return ctx.ok(ctx.db.one(ctx.sql("risk.get"), List.of(id, projectId)));
    }

    private static boolean isBlank(Object v) {
        return v == null || String.valueOf(v).isBlank();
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
