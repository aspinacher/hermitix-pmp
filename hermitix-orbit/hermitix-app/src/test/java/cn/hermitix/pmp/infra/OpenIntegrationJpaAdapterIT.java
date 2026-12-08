package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;

import cn.hermitix.pmp.access.OpenIntegrationService;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-34：开放集成域 jpa 模式 H2 往返（Key 生命周期＋投递幂等）。
 */
@SpringBootTest(properties = "hermitix.persistence.open=jpa")
class OpenIntegrationJpaAdapterIT {

    @Autowired
    private OpenIntegrationJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：开放集成域 H2 往返（Key 签发/撤销＋投递落库回读）")
    void openRoundTrip() throws Exception {
        var service = new OpenIntegrationService(adapter,
                Instant.parse("2026-12-07T10:00:00Z"));
        // Key 签发→回读
        service.issueKey("KEY-J", "外部系统", true, "secret-j");
        assertEquals("外部系统", adapter.findKey("KEY-J").orElseThrow().holder());
        // 撤销→回读
        service.revokeKey("KEY-J");
        assertEquals(true, adapter.findKey("KEY-J").orElseThrow().revoked());
        // 投递落库→回读
        service.deliverWebhook("DL-J", "EVT-J", "https://" + "ext-j" + "/hook", true);
        assertEquals("SENT", adapter.findDelivery("DL-J").orElseThrow().state());
    }
}
