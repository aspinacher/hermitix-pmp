package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * **运行记录**：一次编排执行的明细、历史与删除。
 *
 * <ul>
 *   <li>{@code GET /runs/{runId}} —— 单次运行的每步结果（含命令 / 状态 / 退出码 / 输出）；</li>
 *   <li>{@code GET /pipelines/{id}/runs} —— 某编排最近若干次运行；</li>
 *   <li>{@code DELETE /runs/{runId}} —— 删一条运行记录（冒烟 reset 与手工清理用）。</li>
 * </ul>
 *
 * <p>步骤结果**内联**在 {@code ops_run.results}（JSON），不建 run_step 表：一次运行读回来
 * 就是要整体看的，拆表只会让「看一次运行」变成 join。</p>
 *
 * <p>为什么要有 DELETE：ops_run **没有列表接口**（它按 pipeline 归集），于是删 pipeline
 * 之后无主 run 会一直留在库里。下次新建的 pipeline 复用自增 id 时，按 pipeline_id 查历史
 * 就会把旧 run 一起带出来——表现为「新建的编排读到上一次的步骤」。</p>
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
        Map<String, Object> run = ctx.db.one(ctx.sql("run.select"), Arrays.asList(runId));
        return run == null ? ctx.error(1004, "运行记录不存在") : ctx.ok(run);
    }

    private Object history(ScriptContext ctx, long pipelineId) {
        List<Map<String, Object>> rows = ctx.db.list(ctx.sql("run.listByPipeline"), Arrays.asList(pipelineId));
        return ctx.ok(rows);
    }

    private Object remove(ScriptContext ctx, long runId) {
        ctx.db.execute(ctx.sql("run.delete"), List.of(runId));
        return ctx.ok(Map.of("deleted", true));
    }
}
