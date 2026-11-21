package com.bb_docs.hermitix.orbit.plan;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ScheduledTaskHandler;
import org.quartz.CronExpression;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.text.ParseException;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * **定时计划**（内核 `scheduledTasks` SPI）：把「按 cron 定时」的计划真正跑起来。
 *
 * <p>计划表存了 `schedule_type='CRON'` + `cron_expression`（Quartz 表达式），但此前**只存不跑**——
 * 本任务每分钟扫一遍：对每个设了 cron 的计划（`ARCHIVED` 除外），算「最近一分钟内是否到点」，是则登记一条
 * `plan_execution`（`trigger_type='SCHEDULE'`、操作人为空 = **系统触发**）。</p>
 *
 * <p>任务本身由内核调度器按 `0 * * * * ?`（每分钟）驱动，故每个计划每分钟最多执行一次。
 * 只跑 **ACTIVE** 的 `CRON` 计划（`DRAFT` / `PAUSED` / `ARCHIVED` 不跑）——状态在计划编辑里改。</p>
 */
public class PlanScheduler implements ScheduledTaskHandler {

    private static final Logger log = LoggerFactory.getLogger(PlanScheduler.class);
    /** 判定窗口（秒）：最近一分钟内到点即算——与内核每分钟的驱动节奏一致。 */
    private static final long WINDOW_SECONDS = 60;

    @Override
    public void handle(ScriptContext ctx) {
        List<Map<String, Object>> plans = ctx.db.list(ctx.sql("plan.scheduled.plans"));
        long now = System.currentTimeMillis();
        Date base = new Date(now - WINDOW_SECONDS * 1000);
        for (Map<String, Object> plan : plans) {
            String cron = plan.get("cronExpression") == null ? null : plan.get("cronExpression").toString();
            if (!due(cron, base, now)) {
                continue;
            }
            long projectId = ((Number) plan.get("projectId")).longValue();
            String workType = String.valueOf(plan.get("workType"));
            long planId = ((Number) plan.get("id")).longValue();
            String nowText = ctx.now();
            ctx.db.insert(ctx.sql("plan.execution.insert"),
                    Arrays.asList(projectId, workType, planId, "SCHEDULE", nowText, null, nowText));
            log.info("定时计划到点执行：plan={} project={} workType={} cron={}", planId, projectId, workType, cron);
        }
    }

    /** 该 cron 在 `(base, now]` 内是否到点（包级可见，供单测）。 */
    static boolean due(String cron, Date base, long now) {
        if (cron == null || cron.trim().isEmpty()) {
            return false;
        }
        try {
            Date next = new CronExpression(cron).getNextValidTimeAfter(base);
            return next != null && next.getTime() <= now;
        } catch (ParseException error) {
            log.warn("计划 cron 非法（跳过）：{}", cron);
            return false;
        }
    }
}
