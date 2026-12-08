package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.testing.ChaosService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-51：混沌域 jpa 模式 H2 往返（场景/运行 round-trip——假设前置闸门口径延续）。
 */
@SpringBootTest(properties = "hermitix.persistence.chaos=jpa")
class ChaosJpaAdapterIT {

    @Autowired
    private ChaosJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：混沌域 H2 往返（场景/运行 round-trip）")
    void chaosRoundTrip() throws Exception {
        var service = new ChaosService(adapter,
                Instant.parse("2026-12-07T10:00:00Z"));
        // 场景（假设前置闸门口径：hypothesis 必填）
        service.createScenario("CH-J", "JPA 混沌", "CPU_STRESS", "可用性>99%",
                "节点宕机不影响服务", List.of("node-1", "node-2"), "错误率>50%", "zhangqm");
        assertEquals("JPA 混沌", adapter.findScenario("CH-J").orElseThrow().name());
        // 运行（注入→完成）；runId 约定＝<场景码>/<运行号>（latestRun 按前缀反查场景，
        // 与 ChaosController 拆前缀同一口径）
        service.start("CH-J/RUN-J", "CH-J", "node-1");
        service.complete("CH-J/RUN-J", "稳态保持");
        assertEquals("稳态保持", adapter.runs("CH-J").get(0).injectionResult());
        assertTrue(adapter.runs("CH-J").size() >= 1);
    }
}
