package com.bb_docs.hermitix.orbit.agent;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 回传「是否重试」的判定（{@link ReportRetry#isTransient}，V2-4）：**连不上（0）/ 5xx** 才算瞬时；
 * 4xx 与业务拒绝不重试。
 */
class ReportRetryTests {

    @Test
    void 连不上与5xx算瞬时() {
        assertTrue(ReportRetry.isTransient(0), "连不上（平台重启窗口）应重试");
        assertTrue(ReportRetry.isTransient(500));
        assertTrue(ReportRetry.isTransient(502));
        assertTrue(ReportRetry.isTransient(503));
    }

    @Test
    void 业务与4xx不重试() {
        assertFalse(ReportRetry.isTransient(200), "业务信封 code!=0 时 HTTP 仍是 200，不该重试");
        assertFalse(ReportRetry.isTransient(400));
        assertFalse(ReportRetry.isTransient(404));
    }
}
