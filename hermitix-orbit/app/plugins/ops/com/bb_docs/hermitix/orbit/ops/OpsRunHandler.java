package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * **运行记录**：一次编排执行的明细、历史与删除——S-309 R3-3 起存储为 **Run 资源**（ops_resource）。
 *
 * <ul>
 *   <li>{@code GET /runs/{runId}} —— 单次运行的每步结果（含命令 / 状态 / 退出码 / 输出）；</li>
 *   <li>{@code GET /pipelines/{id}/runs} —— 某编排最近若干次运行；</li>
 *   <li>{@code DELETE /runs/{runId}} —— 删一条运行记录（冒烟 reset 与手工清理用）。</li>
 * </ul>
 *
 * <p>步骤结果**内联**在 Run 资源的 status.results（JSON 串），不建 run_step 表。
 * history 按 spec.pipelineId 过滤——pipelineId 在 spec JSON 内，H2 无 JSON 函数不能 SQL 过滤，
 * 取全量后 Java 侧过滤（规模：冒烟级，量可控）。</p>
 */
public class OpsRunHandler implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        String path = ctx.request.path == null ? "" : ctx.request.path;
        if (path.contains("/pipelines/")) {
            return history(ctx, ctx.pathId());
        }
        if ("DELETE".equals(method)) {
            return remove(ctx, ctx.pathId("runId"));
        }
        return detail(ctx, ctx.pathId("runId"));
    }

    private Object detail(ScriptContext ctx, long runId) {
        Map<String, Object> row = ctx.db.one(ctx.sql("run.select"), Arrays.asList(runId));
        return row == null ? ctx.error(1004, "运行记录不存在") : ctx.ok(OpsSupport.flattenRun(row));
    }

    private Object history(ScriptContext ctx, long pipelineId) {
        List<Map<String, Object>> rows = ctx.db.list(ctx.sql("run.listAll"));
        List<Map<String, Object>> runs = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> run = OpsSupport.flattenRun(row);
            if (run.get("pipelineId") instanceof Number n && n.longValue() == pipelineId) {
                runs.add(run);
                if (runs.size() >= 50) {
                    break;   // 与旧 SQL 的 limit 50 同口径（id desc 排列下取最近 50 条）
                }
            }
        }
        return ctx.ok(runs);
    }

    private Object remove(ScriptContext ctx, long runId) {
        ctx.db.execute(ctx.sql("run.delete"), List.of(runId));
        return ctx.ok(Map.of("deleted", true));
    }
}
