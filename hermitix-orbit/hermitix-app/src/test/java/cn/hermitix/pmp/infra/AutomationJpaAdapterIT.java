package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.testing.AutomationService;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-53：自动化域 jpa 模式 H2 往返（规格版本/运行/flaky 标记三面 round-trip）。
 */
@SpringBootTest(properties = "hermitix.persistence.automation=jpa")
class AutomationJpaAdapterIT {

    @Autowired
    private AutomationJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：自动化域 H2 往返（版本/运行/flaky round-trip）")
    void automationRoundTrip() throws Exception {
        var service = new AutomationService(adapter,
                Instant.parse("2026-12-07T10:00:00Z"));
        // 规格版本（复合键 code|version）
        service.saveSpec("AUTO-J", "junit5", "script content", "PRJ-AP", "zhangqm");
        assertEquals(1, adapter.latestVersion("AUTO-J"));
        assertEquals("script content", adapter.findSpec("AUTO-J", 1).orElseThrow().script());
        // 运行（attempt 重试链——6 参；trigger 取白名单枚举 MANUAL/SCHEDULED/EVENT）
        service.run("RUN-J", "AUTO-J", "SCHEDULED", "FAILED", "RETRY_ONCE", 1);
        assertEquals(1, adapter.runs("AUTO-J").size());
        // 反例：非法触发方式显式拒绝（禁落库一条无口径的运行记录）
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> service.run("RUN-BAD", "AUTO-J", "CI", "PASSED", "", 1));
        assertEquals(1, adapter.runs("AUTO-J").size());
        // flaky 标记（仓方法——服务未暴露标记口，直接经仓验证）
        adapter.markFlaky("AUTO-J", "偶发失败");
        assertTrue(adapter.flakyMarked("AUTO-J"));
        assertEquals(false, adapter.flakyMarked("AUTO-NO"));
    }
}
