package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 干系人登记（LC-02，设计册 05）：charter 内嵌干系人 CRUD——一个 handler 按 method 分派。
 *
 * <p>路由（module.json）：GET/POST .../charters/{id}/stakeholders、PUT/DELETE .../stakeholders/{sid}。</p>
 *
 * <p>口径（设计册 §三边界）：影响度=HIGH 且 角色=DECIDER 的干系人缺联系方式时，
 * 保存**不拒绝**但回 {@code warn} 字段提示（保存即警示由前端呈现；后端给依据）。</p>
 */
public class StakeholderHandler implements ApiHandler {

    private static final Set<String> ROLES = Set.of("DECIDER", "CONTACT", "USER", "OURS");
    private static final Set<String> INFLUENCE = Set.of("HIGH", "MID", "LOW");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);
        // charter 归属校验：路径里的 charter id 必须属于本项目
        long charterId = Long.parseLong(ctx.request.pathVar("id"));
        Map<String, Object> charter = ctx.db.one(ctx.sql("charter.get"), List.of(charterId, projectId));
        if (charter == null) {
            return ctx.error(1004, "立项单不存在");
        }
        // 子资源路径 .../stakeholders/{sid} 时 sid 存在
        String sidRaw = ctx.request.pathVars == null ? null : ctx.request.pathVar("sid");
        boolean hasSid = sidRaw != null && !sidRaw.isBlank();
        switch (method) {
            case "GET":
                if (hasSid) {
                    Map<String, Object> row = ctx.db.one(ctx.sql("stakeholder.get"),
                            List.of(Long.parseLong(sidRaw), charterId));
                    return row == null ? ctx.error(1004, "干系人不存在") : ctx.ok(row);
                }
                return ctx.ok(ctx.db.list(ctx.sql("stakeholder.list"), List.of(charterId)));
            case "POST":
                return save(ctx, charterId, null, body(ctx));
            case "PUT":
                if (!hasSid) {
                    return ctx.error(1001, "缺少干系人 id");
                }
                return save(ctx, charterId, Long.parseLong(sidRaw), body(ctx));
            case "DELETE": {
                if (!hasSid) {
                    return ctx.error(1001, "缺少干系人 id");
                }
                ctx.db.execute(ctx.sql("stakeholder.delete"), List.of(Long.parseLong(sidRaw), charterId));
                return ctx.ok(Map.of("deleted", true));
            }
            default:
                return ctx.error(1001, "不支持的方法 " + method);
        }
    }

    private Object save(ScriptContext ctx, long charterId, Long updateId, Map<String, Object> body) {
        String name = text(body.get("name"));
        if (name == null || name.isBlank()) {
            return ctx.error(1001, "缺少 name");
        }
        String role = upper(body.get("role"));
        if (!ROLES.contains(role)) {
            return ctx.error(1001, "role 须为 DECIDER|CONTACT|USER|OURS");
        }
        String influence = upper(body.get("influence"));
        if (influence == null || influence.isBlank()) {
            influence = "MID";
        }
        if (!INFLUENCE.contains(influence)) {
            return ctx.error(1001, "influence 须为 HIGH|MID|LOW");
        }
        String org = text(body.get("org"));
        String contact = text(body.get("contact"));
        String concern = text(body.get("concern"));
        // 设计册 §三边界：高影响决策人未填联系方式 → 保存照常，但带 warn 回执（前端警示依据）
        String warn = ("HIGH".equals(influence) && "DECIDER".equals(role)
                && (contact == null || contact.isBlank()))
                ? "高影响决策人未填联系方式（沟通与验收锚点，建议补全）" : null;
        if (updateId == null) {
            List<Object> params = new ArrayList<>();
            params.add(charterId);
            params.add(name);
            params.add(role);
            params.add(org);
            params.add(contact);
            params.add(concern);
            params.add(influence);
            params.add(ctx.now());
            long id = ctx.db.insert(ctx.sql("stakeholder.insert"), params);
            Map<String, Object> row = ctx.db.one(ctx.sql("stakeholder.get"), List.of(id, charterId));
            return ctx.ok(withWarn(row, warn));
        }
        Map<String, Object> existing = ctx.db.one(ctx.sql("stakeholder.get"), List.of(updateId, charterId));
        if (existing == null) {
            return ctx.error(1004, "干系人不存在");
        }
        ctx.db.execute(ctx.sql("stakeholder.update"),
                Arrays.asList(name, role, org, contact, concern, influence, updateId, charterId));
        Map<String, Object> row = ctx.db.one(ctx.sql("stakeholder.get"), List.of(updateId, charterId));
        return ctx.ok(withWarn(row, warn));
    }

    private static Map<String, Object> withWarn(Map<String, Object> row, String warn) {
        if (warn == null) {
            return row;
        }
        // row 里可能带 null 值字段（org/contact/concern），HashMap 才吃 null；Map.of 会 NPE
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("row", row);
        out.put("warn", warn);
        return out;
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
