package com.bb_docs.hermitix.orbit.executor;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 上下线 / 维护的共用逻辑：只改相位（Machine.status.phase）；找不到节点返回 1004。
 * S-309 R2：写进 Machine 资源，读改写整列落回。
 *
 * @author aspinacher
 * @since 2026-10-06
 */
final class NodeStatuses {

    private NodeStatuses() {
    }

    static Object set(ScriptContext ctx, String status) {
        long nodeId = ctx.pathId("nodeId");
        Map<String, Object> node = MachineSupport.machine(ctx, nodeId);
        if (node == null) {
            return ctx.error(1004, "节点不存在");
        }
        Map<String, Object> machineStatus = MachineSupport.parse(node.get("status"));
        machineStatus.put("phase", status);
        // S-305：OFFLINE 语义＝回收该节点全部持有（NodeOfflineReleaser 置 FAILED+删 holdings，
        // 不经 report 的 -1），计数须同步归零——否则每轮离线泄漏 1 槽，攒满即「并发已满」假红/真灾。
        // ONLINE/MAINTENANCE 不动计数（MAINTENANCE 下在途作业继续跑，语义不变）。
        if ("OFFLINE".equals(status)) {
            machineStatus.put("runningTasks", 0);
        }
        String now = ctx.now();
        ctx.db.execute(ctx.sql("executor.node.update"),
                Arrays.asList(MachineSupport.toJson(MachineSupport.parse(node.get("spec"))),
                        MachineSupport.toJson(machineStatus), now, nodeId));
        // 节点下线：发布事件，让持有该节点执行的插件回收（见 spec-performance 的 NodeOfflineReleaser）。
        // 跨插件不读表——只发事件名 + 载荷（字符串契约）。
        if ("OFFLINE".equals(status)) {
            ctx.publish("executor.node.offline", Map.of("nodeId", nodeId));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", nodeId);
        result.put("status", status);
        return ctx.ok(result);
    }
}
