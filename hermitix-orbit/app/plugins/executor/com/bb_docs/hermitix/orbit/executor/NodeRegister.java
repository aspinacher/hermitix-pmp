package com.bb_docs.hermitix.orbit.executor;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 执行机**注册**（`POST /api/v1/nodes/register`，需 `executor:manage`）。
 *
 * <p>执行机（agent）进程启动时调一次：报上自己的名字、地址与并发上限。**按名字匹配管理员预建的
 * 节点**——不自动创建。理由：节点是运维资产（谁批准了几台压测机、叫什么、上限多少），执行机只是
 * 「认领」它在清单里的身份；平台侧没有的机器冒出来就注册，等于谁拿到地址谁就能挂机，失去池化
 * 管理的意义。匹配不到或状态是维护中都会被拒，由管理员处理后再注册。</p>
 *
 * <p>注册成功即上线（status.phase = ONLINE）并刷新心跳——「注册」是执行机与平台之间唯一的握手，
 * 不需要再调 online。S-309 R2：认领对象是 **Machine 资源**，响应的 nodeId 即资源 id；
 * 占用计数（runningTasks）归零是注册语义的一部分。</p>
 */
public class NodeRegister implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString().trim();
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "缺少节点名（name）");
        }
        String address = body.get("address") == null ? null : body.get("address").toString().trim();
        Integer concurrency = parseConcurrency(body.get("concurrency"));

        Map<String, Object> node = MachineSupport.byName(ctx, name);
        if (node == null) {
            return ctx.error(1004, "平台没有预建这个节点（请管理员先建节点：" + name + "）");
        }
        Map<String, Object> status = MachineSupport.parse(node.get("status"));
        if ("MAINTENANCE".equals(status.get("phase"))) {
            return ctx.error(1005, "节点在维护中，管理员解除维护后再注册");
        }
        long nodeId = ((Number) node.get("id")).longValue();

        String now = ctx.now();
        // 注册即上线：phase/占用归零/存活时间一起落；并发上限只在显式传入时覆盖（空值沿用节点已有声明）。
        // 读改写整列落回——不区分「传没传并发」的两条 UPDATE，handler 侧统一口径。
        Map<String, Object> spec = MachineSupport.parse(node.get("spec"));
        spec.put("address", address);
        if (concurrency != null) {
            spec.put("concurrency", concurrency);
        }
        status.put("phase", "ONLINE");
        status.put("runningTasks", 0);
        status.put("lastSeen", now);
        ctx.db.execute(ctx.sql("executor.node.update"),
                Arrays.asList(MachineSupport.toJson(spec), MachineSupport.toJson(status), now, nodeId));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("nodeId", nodeId);
        result.put("name", name);
        result.put("status", "ONLINE");
        return ctx.ok(result);
    }

    /** 并发上限：不传则沿用节点已有的；传 0 或负数视为非法（保持原值并忽略） */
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
