package com.bb_docs.hermitix.orbit.executor;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 管理员**预建节点**（`POST /api/v1/nodes`，需 `executor:manage`）。
 *
 * <p>执行机注册是「按名认领」——平台必须先有这个节点它才能上线（见 {@link NodeRegister}）。
 * 本接口就是那个「先有」的入口：管理员报节点名与并发上限，初始相位 OFFLINE，等执行机来认领。
 * S-309 R2：节点=**Machine 资源**（ops_resource，label domain=perf）——返回的 id 即资源 id，
 * 执行机此后的一切调用（心跳/领取）都用它。</p>
 *
 * <p>重名视为已存在：直接返回既有节点（幂等）——运维重放建节点的请求不会报错半截。</p>
 */
public class NodeCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? "" : body.get("name").toString().trim();
        if (name.isEmpty()) {
            return ctx.error(1001, "缺少节点名（name）");
        }
        Integer concurrency = parseConcurrency(body.get("concurrency"));

        Map<String, Object> existing = MachineSupport.byName(ctx, name);
        if (existing != null) {
            Map<String, Object> spec = MachineSupport.parse(existing.get("spec"));
            Map<String, Object> status = MachineSupport.parse(existing.get("status"));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", existing.get("id"));
            result.put("name", name);
            result.put("status", status.get("phase"));
            result.put("concurrency", spec.get("concurrency"));
            return ctx.ok(result);
        }

        String now = ctx.now();
        Map<String, Object> spec = new LinkedHashMap<>();
        if (concurrency != null) {
            spec.put("concurrency", concurrency);
        }
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("phase", "OFFLINE");
        status.put("runningTasks", 0);
        long id = ctx.db.insert(
                ctx.sql("executor.nodeCreate.insert"),
                Arrays.asList(name,
                        MachineSupport.toJson(Map.of("domain", "perf")),
                        MachineSupport.toJson(spec),
                        MachineSupport.toJson(status),
                        UUID.randomUUID().toString().replace("-", ""),
                        ctx.user == null ? null : ctx.user.get("username"),
                        now, now));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("name", name);
        result.put("status", "OFFLINE");
        result.put("concurrency", concurrency);
        return ctx.ok(result);
    }

    /** 并发上限：不传为 null；传 0 或负数视为非法（忽略）。 */
    private static Integer parseConcurrency(Object value) {
        if (value instanceof Number number) {
            int parsed = number.intValue();
            return parsed > 0 ? parsed : null;
        }
        if (value != null) {
            try {
                int parsed = Integer.parseInt(value.toString().trim());
                return parsed > 0 ? parsed : null;
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
