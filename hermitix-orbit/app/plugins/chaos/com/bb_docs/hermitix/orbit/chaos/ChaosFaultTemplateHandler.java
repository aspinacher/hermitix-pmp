package com.bb_docs.hermitix.orbit.chaos;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 混沌**故障模板库**（`POST/GET .../chaos-fault-templates`，`chaos:view` 读，`chaos:manage` 写）——S-147 P1。
 *
 * <p>故障类型 -> 注入参数 schema + 默认稳态假设；数据化，内置 ChaosBlade 常见项，可追加。
 * 演练场景新建时，故障类型必须从这里选（避免「什么故障」与「怎么注入」分叉）。
 * 平台不自研注入器，只做模板台账；真正的注入由 ChaosBlade / Chaos Mesh 做（05 §零A）。</p>
 */
public class ChaosFaultTemplateHandler implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        // 有路径 id 即「单条操作」——与 MockEnvPoolHandler 同一判据（看 pathVars，不看 URL 形状）
        boolean hasId = ctx.request.pathVars != null && ctx.request.pathVars.get("id") != null;
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        if ("GET".equals(method)) {
            return hasId ? detail(ctx) : list(ctx);
        }
        if ("DELETE".equals(method)) {
            return remove(ctx);
        }
        return hasId ? update(ctx) : create(ctx);
    }

    /**
     * 故障模板清单。**全局模板库，不按项目 / 工作类型隔离**——故障类型是「有哪些故障可注入」的
     * 平台级字典（与混沌引擎本身绑定），演练场景才按项目隔离；同一条模板被各项目的场景引用。
     */
    private Object list(ScriptContext ctx) {
        return ctx.ok(ctx.db.list(ctx.sql("chaos.faultTemplate.list"), List.of()));
    }

    /** 故障模板详情。 */
    private Object detail(ScriptContext ctx) {
        long templateId = ctx.pathId();
        Map<String, Object> row = ctx.db.one(ctx.sql("chaos.faultTemplate.get"),
                Arrays.asList(templateId));
        if (row == null) {
            return ctx.error(1004, "故障模板不存在");
        }
        return ctx.ok(row);
    }

    /** 新建故障模板。 */
    private Object create(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        String faultType = text(body.get("faultType"));
        if (faultType == null || faultType.isEmpty()) {
            return ctx.error(1001, "故障类型不能为空");
        }
        String faultName = text(body.get("faultName"));
        if (faultName == null || faultName.isEmpty()) {
            return ctx.error(1001, "故障名称不能为空");
        }
        if (ctx.db.one(ctx.sql("chaos.faultTemplate.existsByType"),
                Arrays.asList(faultType)) != null) {
            return ctx.error(1001, "该故障类型已有模板：" + faultType);
        }
        String now = ctx.now();
        String username = ctx.user == null ? null : (String) ctx.user.get("username");
        long[] id = {0};
        ctx.db.tx(() -> {
            id[0] = ctx.db.insert(ctx.sql("chaos.faultTemplate.insert"),
                    Arrays.asList(faultType, faultName,
                            text(body.get("paramSchema")),
                            text(body.get("defaultSteadyState")),
                            text(body.get("description")),
                            body.get("enabled") instanceof Boolean
                                    ? ((Boolean) body.get("enabled") ? 1 : 0) : 1,
                            username, now, now));
            return null;
        });
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id[0]);
        return ctx.ok(result);
    }

    /** 整体替换故障模板。 */
    private Object update(ScriptContext ctx) {
        long templateId = ctx.pathId();
        if (ctx.db.one(ctx.sql("chaos.faultTemplate.exists"), Arrays.asList(templateId)) == null) {
            return ctx.error(1004, "故障模板不存在");
        }
        Map<String, Object> body = ctx.request.body();
        String faultType = text(body.get("faultType"));
        if (faultType == null || faultType.isEmpty()) {
            return ctx.error(1001, "故障类型不能为空");
        }
        String faultName = text(body.get("faultName"));
        if (faultName == null || faultName.isEmpty()) {
            return ctx.error(1001, "故障名称不能为空");
        }
        // 同一故障类型只允许一个模板
        Map<String, Object> other = ctx.db.one(ctx.sql("chaos.faultTemplate.existsByType"),
                Arrays.asList(faultType));
        if (other != null && numberValue(other.get("id")) != templateId) {
            return ctx.error(1001, "该故障类型已有模板：" + faultType);
        }
        String now = ctx.now();
        ctx.db.execute(ctx.sql("chaos.faultTemplate.update"),
                Arrays.asList(faultType, faultName, text(body.get("paramSchema")),
                        text(body.get("defaultSteadyState")),
                        text(body.get("description")),
                        body.get("enabled") instanceof Boolean
                                ? ((Boolean) body.get("enabled") ? 1 : 0) : 1,
                        now, templateId));
        return ctx.ok(Map.of("id", templateId));
    }

    /** 删除故障模板：被场景引用时禁删。 */
    private Object remove(ScriptContext ctx) {
        long templateId = ctx.pathId();
        if (ctx.db.one(ctx.sql("chaos.faultTemplate.exists"), Arrays.asList(templateId)) == null) {
            return ctx.error(1004, "故障模板不存在");
        }
        // TODO 接 S-156 回收站：被演练场景引用时禁删，提示被哪些场景用
        ctx.db.tx(() -> {
            ctx.db.execute(ctx.sql("chaos.faultTemplate.delete"), Arrays.asList(ctx.now(), templateId));
            return null;
        });
        return ctx.ok(Map.of("deleted", true));
    }

    private static String text(Object value) {
        return value == null || value.toString().trim().isEmpty() ? null : value.toString().trim();
    }

    private static long numberValue(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : 0L;
    }
}
