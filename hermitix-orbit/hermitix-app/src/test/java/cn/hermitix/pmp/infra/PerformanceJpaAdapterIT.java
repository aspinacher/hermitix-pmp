package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.testing.PerformanceService;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-48：性能域 jpa 模式 H2 往返（脚本/场景/运行/采样/报告五面 round-trip）。
 */
@SpringBootTest(properties = "hermitix.persistence.performance=jpa")
class PerformanceJpaAdapterIT {

    @Autowired
    private PerformanceJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：性能域 H2 往返（五面 round-trip）")
    void performanceRoundTrip() throws Exception {
        var service = new PerformanceService(adapter,
                Instant.parse("2026-12-07T10:00:00Z"));
        // 脚本（DSL 校验谓词——恒真示例）
        service.saveScript("PS-J", "JPA 脚本", "GIVEN load WHEN run", "zhangqm", d -> true);
        assertEquals("JPA 脚本", adapter.findScript("PS-J").orElseThrow().name());
        // 场景
        service.createScenario("SC-J", "JPA 场景", "PS-J", 10, 60);
        assertEquals(10, adapter.findScenario("SC-J").orElseThrow().threadCount());
        // 运行（runId 服务端语义由触发描述承载）
        service.run("SC-J", "RUN-J");
        assertEquals(1, adapter.runs("SC-J").size());
        // 采样
        service.recordMonitor("MS-J", "RUN-J", 1200, 85, 2);
        assertEquals(1, adapter.samples("RUN-J").size());
        // 报告
        service.generateReport("PR-J", "RUN-J", "JPA 报告", "zhangqm");
        assertTrue(adapter.reports("RUN-J").size() >= 1);
    }
}
