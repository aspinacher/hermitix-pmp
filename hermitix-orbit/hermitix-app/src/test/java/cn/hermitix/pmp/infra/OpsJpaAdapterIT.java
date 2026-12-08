package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.mgmt.OpsService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-39：运维域 jpa 模式 H2 往返（规则/池 CSV 序列化/事件三聚合）。
 */
@SpringBootTest(properties = "hermitix.persistence.ops=jpa")
class OpsJpaAdapterIT {

    @Autowired
    private OpsJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：运维域 H2 往返（规则/池/事件 round-trip）")
    void opsRoundTrip() throws Exception {
        var service = new OpsService(adapter, new cn.hermitix.pmp.mgmt.AuditService(
                new cn.hermitix.pmp.mgmt.AuditService.Repository() {
                    @Override
                    public List<cn.hermitix.pmp.mgmt.AuditService.AuditEntry> entries() {
                        return List.of();
                    }

                    @Override
                    public void put(cn.hermitix.pmp.mgmt.AuditService.AuditEntry entry) {
                    }

                    @Override
                    public int purgeByObject(String objectType, String objectCode) {
                        return 0;
                    }
                }), Instant.parse("2026-12-07T10:00:00Z"));
        // 诊断规则
        service.addRule("RULE-J", "CPU>90", 1, "SCALE_UP", "zhangqm");
        assertEquals(1, adapter.rules().size());
        // 资源池（CSV 序列化）
        service.definePool("pool-a", List.of("RES-1", "RES-2"));
        assertEquals(List.of("RES-1", "RES-2"), adapter.pool("pool-a"));
        // 值班事件
        service.openIncident("INC-J", "JPA 事件", "P1");
        assertTrue(adapter.incidents().size() >= 1);
    }
}
