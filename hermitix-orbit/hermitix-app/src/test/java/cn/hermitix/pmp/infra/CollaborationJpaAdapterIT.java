package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.mgmt.CollaborationService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

/**
 * QA-33：协作域 jpa 模式 H2 往返（六聚合：迭代/看板/纪要/便签/工时/汇报）。
 */
@SpringBootTest(properties = "hermitix.persistence.collab=jpa")
@TestPropertySource(properties = "hermitix.persistence.collab=jpa")
class CollaborationJpaAdapterIT {

    @Autowired
    private CollaborationJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：协作域 H2 往返（六聚合 round-trip）")
    void collabRoundTrip() throws Exception {
        var service = new CollaborationService(adapter, new cn.hermitix.pmp.mgmt.AuditService(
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
                }),
                Instant.parse("2026-12-07T10:00:00Z"));
        // 迭代
        service.createIteration("IT-J", "JPA 迭代");
        assertEquals("IT-J", adapter.findIteration("IT-J").orElseThrow().code());
        // 看板
        assertEquals(2, service.importBoard("IT-J", List.of(
                new CollaborationService.BoardCard("C-J1", "IT-J", "DONE", "卡A"),
                new CollaborationService.BoardCard("C-J2", "IT-J", "TODO", "卡B"))));
        assertEquals(2, adapter.board("IT-J").size());
        assertEquals(0.5, service.progress("IT-J"), 0.001);
        // 纪要
        service.attachMinutes("MEET-J", "DOC-J");
        assertEquals(java.util.Optional.of("DOC-J"), adapter.findMinutes("MEET-J"));
        // 便签
        service.createSticky("SK-J", "IT-J", "随手记", "zhangqm");
        assertEquals("随手记", adapter.findSticky("SK-J").orElseThrow().content());
        assertEquals(1, adapter.stickiesByIteration("IT-J").size());
        // 工时
        service.logWork("W-J", "IT-J", "zhangqm", 6);
        assertEquals(6.0, service.workHoursByIteration().get("IT-J"), 0.001);
        // 汇报
        service.logReport("WR-J", "IT-J", "zhangqm", "JPA 汇报");
        assertEquals(1, service.reports("IT-J").size());
        // 全链自洽（进度/汇总在持久化仓上成立）
        assertTrue(adapter.workHours().size() >= 1);
        assertTrue(adapter.reports().size() >= 1);
    }
}
