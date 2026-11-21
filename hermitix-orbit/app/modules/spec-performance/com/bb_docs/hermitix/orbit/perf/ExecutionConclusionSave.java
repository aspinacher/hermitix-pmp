package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 给若干次执行**下结论**（`POST .../executions/conclusion`，需 `scenario:manage`）。
 *
 * <p>结论是**人**对这次压测的判断：`PENDING`（待定）/ `PASS`（通过）/ `FAIL`（不通过）/ `IGNORED`（忽略）。
 * 它与执行的**状态**是两件事：状态来自压测结果（成功 / 失败），结论来自人的判断。
 * 场景跑完后再由人在「测试记录」里设置。</p>
 *
 * <p>请求体 `{executionIds: [1, 2], state: "PASS", note: "回归基准"}`——**一次可设置多条**（批量）；
 * 只处理属于当前工作空间的执行，别的忽略。传 `state` 为空按 `PENDING` 处理。</p>
 */
public class ExecutionConclusionSave implements ApiHandler {

    private static final List<String> STATES = List.of("PENDING", "PASS", "FAIL", "IGNORED");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        Map<String, Object> body = ctx.request.body();
        String state = PerfSupport.text(body.get("state"), "PENDING");
        if (!STATES.contains(state)) {
            return ctx.error(1001, "结论只能是 " + String.join(" / ", STATES));
        }
        String note = PerfSupport.text(body.get("note"), null);
        String operator = ctx.user == null ? null : String.valueOf(ctx.user.get("username"));

        List<Long> ids = new ArrayList<>();
        Object raw = body.get("executionIds");
        if (raw instanceof List) {
            for (Object item : (List<?>) raw) {
                Long id = PerfSupport.asLong(item);
                if (id != null) {
                    ids.add(id);
                }
            }
        }
        if (ids.isEmpty()) {
            return ctx.error(1001, "请给出要设置的执行记录（executionIds）");
        }

        String now = ctx.now();
        int updated = 0;
        for (Long executionId : ids) {
            if (ctx.db.one(ctx.sql("spec-performance.execution.idExists"),
                    Arrays.asList(executionId, projectId, workType)) == null) {
                continue;   // 不属于本工作空间的执行：忽略，不报错
            }
            int changed = ctx.db.execute(ctx.sql("spec-performance.conclusion.update"),
                    Arrays.asList(state, note, operator, now, executionId));
            if (changed == 0) {
                ctx.db.insert(ctx.sql("spec-performance.conclusion.insert"),
                        Arrays.asList(executionId, state, note, operator, now));
            }
            updated++;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("updated", updated);
        result.put("state", state);
        return ctx.ok(result);
    }
}
