package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.mgmt.RiskService;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-35：风险域 jpa 模式 H2 往返（登记/评估/升级全链＋归档标记）。
 */
@SpringBootTest(properties = "hermitix.persistence.risk=jpa")
class RiskJpaAdapterIT {

    @Autowired
    private RiskJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：风险域 H2 往返（登记→评估→升级 projectCode 透传＋归档标记）")
    void riskRoundTrip() throws Exception {
        var service = new RiskService(adapter, changeId -> false,
                new RiskService.IncidentPort() {
                    @Override
                    public java.util.Optional<String> findBySummary(String summary) {
                        return java.util.Optional.empty();
                    }

                    @Override
                    public String open(String riskCode, String summary, String level) {
                        return "OPS-" + riskCode;
                    }
                },
                Instant.parse("2026-12-07T10:00:00Z"));
        // 登记（projectCode 锚定）
        RiskService.Risk risk = service.register("RK-J", "JPA 风险", "P2", "PRJ-J", "zhangqm");
        assertEquals("PRJ-J", adapter.find("RK-J").orElseThrow().projectCode());
        // 评估→升级（projectCode 透传）
        service.evaluate("RK-J", "P1");
        RiskService.Risk escalated = service.escalateToOps("RK-J");
        assertEquals("ESCALATED", escalated.state());
        assertEquals("PRJ-J", adapter.find("RK-J").orElseThrow().projectCode());
        assertEquals("OPS-RK-J", escalated.incidentCode());
        // 归档标记
        adapter.markBaselineArchived("BL-J");
        assertTrue(adapter.baselineArchived("BL-J"));
        assertFalse(adapter.baselineArchived("BL-NO"));
    }
}
