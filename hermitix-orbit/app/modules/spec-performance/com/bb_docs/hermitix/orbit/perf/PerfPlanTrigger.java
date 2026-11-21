package com.bb_docs.hermitix.orbit.perf;

import java.util.LinkedHashMap;
import java.util.Map;

/** 压测计划触发方式归一化：`MANUAL` / `CRON`（要 cron）/ `ONCE`（要 scheduledAt）。 */
final class PerfPlanTrigger {

    private PerfPlanTrigger() {
    }

    static Map<String, Object> normalize(Map<String, Object> body) {
        Map<String, Object> result = new LinkedHashMap<>();
        Object triggerValue = body.get("triggerType");
        String triggerType = (triggerValue == null || triggerValue.toString().isEmpty()
                ? "MANUAL" : triggerValue.toString().trim()).toUpperCase();
        if (!triggerType.equals("MANUAL") && !triggerType.equals("CRON") && !triggerType.equals("ONCE")) {
            result.put("error", "triggerType 只能是 MANUAL / CRON / ONCE");
            return result;
        }
        Object cronValue = body.get("cronExpression");
        String cron = cronValue == null ? null : cronValue.toString().trim();
        Object scheduledValue = body.get("scheduledAt");
        String scheduledAt = scheduledValue == null ? null : scheduledValue.toString().trim();
        if (triggerType.equals("CRON") && (cron == null || cron.isEmpty())) {
            result.put("error", "定时执行需要填 cron 表达式");
            return result;
        }
        if (triggerType.equals("ONCE") && (scheduledAt == null || scheduledAt.isEmpty())) {
            result.put("error", "指定时间执行需要填运行时间");
            return result;
        }
        result.put("triggerType", triggerType);
        result.put("cronExpression", cron);
        result.put("scheduledAt", scheduledAt);
        return result;
    }
}
