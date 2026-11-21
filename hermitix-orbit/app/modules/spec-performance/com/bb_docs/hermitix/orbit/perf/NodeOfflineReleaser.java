package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.EventHandler;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * **节点离线 → 回收该节点持有的执行**（订阅 `executor.node.offline`；对应「压测执行机设计」§八 遗留 V2-5）。
 *
 * <p>执行机领走作业后掉线，作业会一直停在 RUNNING、并发位也一直占着。收到「节点下线」事件时，把该节点
 * 持有的执行置 **FAILED**（note 记「执行机离线，执行中断」）并删掉持有行（释放并发位）。
 * **不跨插件读表**——只认事件名与载荷 `nodeId`（executor 未装 / 未启用时没人发布，什么也不发生）。</p>
 */
public class NodeOfflineReleaser implements EventHandler {

    private static final String EVENT = "executor.node.offline";

    @Override
    public void handle(ScriptContext ctx) {
        if (!EVENT.equals(ctx.event)) {
            return;
        }
        Long nodeId = PerfSupport.asLong(ctx.payload == null ? null : ctx.payload.get("nodeId"));
        if (nodeId == null) {
            return;
        }
        String now = ctx.now();
        List<Map<String, Object>> held = ctx.db.list(
                ctx.sql("spec-performance.executionNode.listByNode"),
                Arrays.asList(nodeId));
        for (Map<String, Object> row : held) {
            Long executionId = PerfSupport.asLong(row.get("executionId"));
            if (executionId == null) {
                continue;
            }
            ctx.db.execute(ctx.sql("spec-performance.execution.failRunning"),
                    Arrays.asList(now, "执行机离线，执行中断", executionId));
            ctx.db.execute(ctx.sql("spec-performance.executionNode.delete"), Arrays.asList(executionId));
        }
        // S-305 等价语义：离线回收同步归零占用位（S-309 R2：Machine.status.runningTasks）
        PerfSupport.clearMachineRunning(ctx, nodeId);
    }
}
