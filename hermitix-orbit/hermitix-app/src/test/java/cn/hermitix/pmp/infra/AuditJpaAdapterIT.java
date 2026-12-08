package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;

import cn.hermitix.pmp.mgmt.AuditService;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-38：审计域 jpa 模式 H2 往返（put/entries/purgeByObject——跨域共享仓）。
 */
@SpringBootTest(properties = "hermitix.persistence.audit=jpa")
class AuditJpaAdapterIT {

    @Autowired
    private AuditJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：审计域 H2 往返（落库/清单/按对象清理）")
    void auditRoundTrip() {
        adapter.put(new AuditService.AuditEntry("AUD-J1", "zhangqm", "PROJECT", "p1",
                null, "ACTIVE", Instant.parse("2026-12-07T10:00:00Z")));
        adapter.put(new AuditService.AuditEntry("AUD-J2", "zhangqm", "PROJECT", "p1",
                "ACTIVE", "CLOSED", Instant.parse("2026-12-07T10:05:00Z")));
        adapter.put(new AuditService.AuditEntry("AUD-J3", "lisi", "RELEASE", "REL-J",
                null, "SENT", Instant.parse("2026-12-07T10:06:00Z")));
        assertEquals(3, adapter.entries().size());
        // 按对象清理（PROJECT/p1 两条——返回清理数）
        assertEquals(2, adapter.purgeByObject("PROJECT", "p1"));
        assertEquals(1, adapter.entries().size());
        assertEquals("REL-J", adapter.entries().get(0).objectCode());
    }
}
