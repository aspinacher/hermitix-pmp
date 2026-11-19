package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * **停止**一次正在运行的压测（`POST .../executions/{id}/stop`，需 `scenario:manage`）。
 *
 * <p>把执行从 `PENDING` / `RUNNING` 置为 `STOPPED` 并写结束时间；已结束的执行拒绝（冲突）。
 * 真实部署里，`STOPPED` 就是发给执行节点的停机信号——执行节点轮询到该状态即中止压测
 * （任务下发/心跳本身尚未实现，见 README 的「下一步」）。</p>
 */
public class ExecutionStop implements ApiHandler {

    private static final List<String> IN_FLIGHT = List.of("PENDING", "RUNNING");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long executionId = ctx.pathId();

        Map<String, Object> execution = ctx.db.one(
                ctx.sql("spec-performance.execution.getForStop"),
                Arrays.asList(executionId, projectId, workType));
        if (execution == null) {
            return ctx.error(1004, "执行记录不存在");
        }
        String status = String.valueOf(execution.get("status"));
        if (!IN_FLIGHT.contains(status)) {
            throw ApiException.conflict("该执行已结束（" + status + "），无法停止");
        }

        ctx.db.execute(ctx.sql("spec-performance.execution.stop"),
                Arrays.asList(ctx.now(), executionId));
        // 停止**不释放持有**：执行机还跑着这条执行，心跳要能从 holdings 看到 STOPPED
        // 才会去停引擎；真正的释放与删行发生在执行机回传终态报告时（ExecutionReportSave）。

        // 广播「执行状态变化」：看板据此把卡片**回退**（停止不是完成，不该进 Done 阶段）
        ctx.publish(PerfSupport.EVENT_EXECUTION_CHANGED, PerfSupport.payload(
                "executionId", executionId, "scenarioId", execution.get("scenarioId"),
                "scenarioName", execution.get("scenarioName"), "projectId", projectId, "workType", workType,
                "status", "STOPPED", "operator", ctx.user == null ? null : ctx.user.get("username")));
        return ctx.ok(Map.of("executionId", executionId, "status", "STOPPED"));
    }
}
