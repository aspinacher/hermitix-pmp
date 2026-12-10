package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.testing.DefectService;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-54：缺陷域 jpa 模式 H2 往返（双消费者共享仓语义——fromCase 来源锚定/证据/CSV）。
 */
@SpringBootTest(properties = "hermitix.persistence.defect=jpa")
class DefectJpaAdapterIT {

    @Autowired
    private DefectJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：缺陷域 H2 往返（fromCase 来源锚定/证据/CSV round-trip）")
    void defectRoundTrip() throws Exception {
        var service = new DefectService(adapter,
                Instant.parse("2026-12-07T10:00:00Z"));
        // fromCase（来源锚定口径——sourceCase 保留）
        service.fromCase("DF-J", "EXT-J", "JPA 缺陷", "P1", "PRJ-AP", "external");
        var defect = adapter.find("DF-J").orElseThrow();
        assertEquals("EXT-J", defect.sourceCase());
        // 状态流转（单向链 OPEN→FIXING→VERIFYING→CLOSED）＋verifyNote
        service.transition("DF-J", DefectService.DefectStatus.FIXING);
        service.transition("DF-J", DefectService.DefectStatus.VERIFYING);
        service.close("DF-J", "验证通过");
        assertEquals("验证通过", adapter.find("DF-J").orElseThrow().verifyNote());
        // 证据
        service.attach("EV-J", "DF-J", "evidence.log", "s3://defect/ev-j");
        assertEquals(1, adapter.evidences("DF-J").size());
        // linkedCases CSV 反序列化（双向关联登记：转缺陷必含来源用例）
        assertTrue(adapter.find("DF-J").orElseThrow().linkedCases().contains("EXT-J"));
    }
}
