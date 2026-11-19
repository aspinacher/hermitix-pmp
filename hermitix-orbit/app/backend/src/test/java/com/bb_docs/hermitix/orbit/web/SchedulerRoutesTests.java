package com.bb_docs.hermitix.orbit.web;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * cron 实时预览（S-44，{@link SchedulerRoutes#nextRuns}）：合法表达式给接下来 5 次触发时刻，
 * 非法 / 空即时报 `valid:false`（不静默）。
 *
 * @author aspinacher
 * @since 2026-10-27
 */
class SchedulerRoutesTests {

    @Test
    void validCronGivesFiveNextRunsAtTheRightTime() {
        Map<String, Object> result = SchedulerRoutes.nextRuns("0 0 2 * * ?");
        assertEquals(Boolean.TRUE, result.get("valid"), String.valueOf(result));
        List<?> next = (List<?>) result.get("next");
        assertEquals(5, next.size(), "应给 5 次：" + next);
        for (Object time : next) {
            assertTrue(String.valueOf(time).endsWith("02:00:00"), "每天 2 点：" + time);
        }
    }

    @Test
    void invalidCronIsReportedNotSwallowed() {
        Map<String, Object> result = SchedulerRoutes.nextRuns("not a cron");
        assertEquals(Boolean.FALSE, result.get("valid"), String.valueOf(result));
        assertNotNull(result.get("error"), "应带回错误说明");
    }

    @Test
    void emptyCronIsReported() {
        assertEquals(Boolean.FALSE, SchedulerRoutes.nextRuns("   ").get("valid"));
        assertEquals(Boolean.FALSE, SchedulerRoutes.nextRuns(null).get("valid"));
    }
}
