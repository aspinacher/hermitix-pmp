package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 执行机**上报进度**（`POST .../executions/{id}/progress`，需 `executor:manage`）。
 *
 * <p>执行机跑压测时周期性（约 10s）调本接口：进度百分比 + 最新指标快照（活跃线程 / TPS / 错误数）。
 * 写 `perf_execution_node`（一条执行一行，claim 时已建行，这里落进度列）。**进度不写 perf_execution**：
 * 它是给人看的记录，实时高频更新放扩展表。</p>
 *
 * <p>同时**顺带充当停止通道的另一半**：响应带回该执行当前的平台状态——执行机发现平台已把
 * 状态置为 STOPPED（用户点了「停止」）即停引擎。不建推送通道：进度本来就是周期性的，
 * 停止指令搭它的顺风车，少一条长连接。</p>
 * <p>路由挂平台级（`/api/v1/executions/{id}/progress`）：进度由执行机直调，它从 claim 拿到的
 * 就是全局执行 id，不需要（也不应）走项目路径段的成员校验。</p>
 */
public class ExecutionProgress implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long executionId = ctx.pathId();
        Map<String, Object> body = ctx.request.body();

        Map<String, Object> execution = ctx.db.one(
                ctx.sql("spec-performance.execution.getForProgress"), List.of(executionId));
        if (execution == null) {
            return ctx.error(1004, "执行记录不存在");
        }

        Integer pct = PerfSupport.asInt(body.get("pct"));
        // 快照原样存 JSON 字符串（执行机侧组好），平台不解析语义、只透传给前端
        Object snapshot = body.get("snapshot");
        String progressJson = snapshot == null ? null : snapshot.toString();
        String now = ctx.now();
        // 进度落扩展表 perf_execution_node（一条执行一行，claim 已建行）；pct / 快照可为空，
        // 参数表用 Arrays.asList（List.of 遇 null 会 NPE → 500）。
        // 行不存在时更新 0 行即止——不补插：进度上报里没有节点身份（node_id 非空约束），
        // 且协议上进度必然发生在 claim 之后，账不到节点的残留静默丢弃即可。
        ctx.db.execute(
                ctx.sql("spec-performance.executionNode.updateProgress"),
                Arrays.asList(pct, progressJson, now, executionId));

        // 响应带回平台状态：执行机据此发现 STOPPED（见类注释）
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", execution.get("status"));
        return ctx.ok(result);
    }
}
