package com.bb_docs.hermitix.orbit.executor;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 执行机**心跳**（`POST /api/v1/nodes/{nodeId}/heartbeat`，需 `executor:manage`）。
 *
 * <p>执行机周期性（空闲期与领取轮询合并，约 5s）上报：CPU / 内存使用率。S-309 R2 起写进
 * Machine.status（cpuUsage / memoryUsage / lastSeen）——**心跳是「证明活着」的低成本写**，
 * 不做任何调度判断（派活判断在 claim 里做）。</p>
 *
 * <p>响应带回该节点**持有任务的执行平台状态**：执行机发现某条执行在平台侧已被置为 STOPPED
 * （用户在页面上点了停止），即停掉本地引擎。这就是「停止指令通道」——不建推送，搭心跳的顺风车，
 * 平台与执行机之间保持纯 PULL 模型。</p>
 */
public class NodeHeartbeat implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long nodeId = ctx.pathId("nodeId");
        Map<String, Object> body = ctx.request.body();

        Map<String, Object> node = MachineSupport.machine(ctx, nodeId);
        if (node == null) {
            return ctx.error(1004, "节点不存在");
        }

        Object cpu = body.get("cpuUsage");
        Object memory = body.get("memoryUsage");
        String now = ctx.now();
        // S-33（上游 P-15）：心跳**不写 runningTasks**——计数唯一属主是 claim/finish 的增减写；
        // 心跳覆盖写与增减写打架，正是「running_tasks 只增不减」的根。body 里的 runningTasks
        // 仅作为响应证据丢弃，不再落库。
        Map<String, Object> status = MachineSupport.parse(node.get("status"));
        status.put("cpuUsage", cpu);
        status.put("memoryUsage", memory);
        status.put("lastSeen", now);
        ctx.db.execute(ctx.sql("executor.node.update"),
                Arrays.asList(MachineSupport.toJson(MachineSupport.parse(node.get("spec"))),
                        MachineSupport.toJson(status), now, nodeId));

        // 该节点持有的、平台已给出**终局指令或仍在跑**的执行状态——执行机据此发现
        // STOPPED（用户点了停止）即停引擎；DONE/FAILED/STOPPED 是它自己的回传，重取一遍无害
        // （停止完成后执行机回传报告，下次心跳 holdings 就空了）。
        List<Map<String, Object>> holdings = ctx.db.list(
                ctx.sql("executor.nodeHeartbeat.holdings"),
                List.of(nodeId));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("nodeId", nodeId);
        result.put("holdings", holdings);
        return ctx.ok(result);
    }
}
