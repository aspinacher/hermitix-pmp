package com.bb_docs.hermitix.orbit.plan;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 更新计划（`PUT .../plans/{id}`，需 `plan:manage`）——整体替换，`scheduleType` 由 cron 推导。
 *
 * <p>本轮补上**状态流转**：`status` 可在 DRAFT / ACTIVE / PAUSED / ARCHIVED 间改（**只有 ACTIVE 的
 * `CRON` 计划会被内核调度器按时执行**，见 `PlanScheduler`）。未传或非法则**保持原状态**——
 * 整体替换不该把状态悄悄改没。</p>
 */
public class PlanUpdate implements ApiHandler {

    /** 计划状态白名单：草稿 / 生效 / 暂停 / 归档。 */
    static final List<String> STATUSES = List.of("DRAFT", "ACTIVE", "PAUSED", "ARCHIVED");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        Map<String, Object> existing = ctx.db.one(ctx.sql("plan.statusById"),
                Arrays.asList(id, projectId, workType));
        if (existing == null) {
            return ctx.error(1004, "计划不存在");
        }

        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString();
        if (name == null || name.trim().isEmpty()) {
            return ctx.error(1001, "计划名称不能为空");
        }

        String cron = body.get("cronExpression") == null ? null : body.get("cronExpression").toString();
        boolean hasCron = cron != null && !cron.trim().isEmpty();
        List<Object> params = new ArrayList<>();
        params.add(body.get("name"));
        params.add(body.get("description"));
        params.add(body.get("environment"));
        params.add(PlanSupport.joinCaseIds(body.get("caseIds")));
        params.add(statusOf(body.get("status"), existing.get("status")));
        params.add(hasCron ? "CRON" : "MANUAL");
        params.add(cron);
        params.add(ctx.now());
        params.add(id);
        ctx.db.execute(ctx.sql("plan.update"), params);
        return ctx.ok(Map.of("id", id));
    }

    /** 归一化状态：白名单内取之；未给 / 非法则**保持原状态**。 */
    static String statusOf(Object value, Object current) {
        String status = value == null ? null : value.toString().trim().toUpperCase(Locale.ROOT);
        if (status != null && STATUSES.contains(status)) {
            return status;
        }
        return current == null ? "DRAFT" : current.toString();
    }
}
