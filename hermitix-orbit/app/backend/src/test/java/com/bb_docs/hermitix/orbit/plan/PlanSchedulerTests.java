package com.bb_docs.hermitix.orbit.plan;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 计划**定时任务**的到点判定：cron 在 `(base, now]` 窗口内是否触发。
 *
 * <p>用真 Quartz cron 钉住「每分钟」的语义——保证调度器**不漏触发、也不重复触发**。测试只用**与
 * 时区无关**的「每分钟」表达式（`0 * * * * ?`），避免受运行环境时区影响。</p>
 */
class PlanSchedulerTests {

    /** 窗口跨过整分 → 到点。 */
    @Test
    void everyMinuteFiresWhenWindowCrossesBoundary() {
        long now = Instant.parse("2026-10-14T10:01:30Z").toEpochMilli();
        assertTrue(PlanScheduler.due("0 * * * * ?", new Date(now - 60_000), now), "跨过 10:01:00 应到点");
    }

    /** 窗口未跨过整分（同一分钟内重复 tick）→ 不到点，不重复触发。 */
    @Test
    void everyMinuteDoesNotRefireWithinSameWindow() {
        long now = Instant.parse("2026-10-14T10:00:20Z").toEpochMilli();
        assertFalse(PlanScheduler.due("0 * * * * ?", new Date(now - 15_000), now),
                "窗口 (10:00:05, 10:00:20] 不含整分，不应到点");
    }

    /** 空 / 非法 cron → 不到点（不抛）。 */
    @Test
    void invalidCronIsIgnored() {
        long now = System.currentTimeMillis();
        assertFalse(PlanScheduler.due(null, new Date(now - 60_000), now));
        assertFalse(PlanScheduler.due("  ", new Date(now - 60_000), now));
        assertFalse(PlanScheduler.due("not-a-cron", new Date(now - 60_000), now));
    }
}
