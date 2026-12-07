package cn.hermitix.pmp.mgmt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import cn.hermitix.pmp.mgmt.AuditService.AuditEntry;
import cn.hermitix.pmp.mgmt.AuditService.RejectedException;
import cn.hermitix.pmp.mgmt.AuditService.RejectedException.Reason;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AuditServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final InMemoryRepository repository = new InMemoryRepository();
    private AuditService service;

    private static final class InMemoryRepository implements AuditService.Repository {
        private final List<AuditEntry> data = new ArrayList<>();

        @Override
        public List<AuditEntry> entries() {
            return List.copyOf(data);
        }

        @Override
        public void put(AuditEntry entry) {
            data.add(entry);
        }

        @Override
        public int purgeByObject(String objectType, String objectCode) {
            List<AuditEntry> keep = data.stream()
                    .filter(e -> !(e.objectType().equals(objectType)
                            && e.objectCode().equals(objectCode)))
                    .toList();
            int purged = data.size() - keep.size();
            data.clear();
            data.addAll(keep);
            return purged;
        }
    }

    @BeforeEach
    void setUp() {
        service = new AuditService(repository, NOW);
    }

    @Test
    @DisplayName("正例：留痕五元组齐备（操作者/对象/前后值/时间可追）")
    void recordFullTrace() {
        service.record("A-1", "zhangqm", "REQUIREMENT", "FR-1", "DRAFT", "REVIEWING");
        AuditEntry entry = service.entriesFor("REQUIREMENT", "FR-1").get(0);
        assertEquals("zhangqm", entry.operator());
        assertEquals("DRAFT", entry.beforeValue());
        assertEquals("REVIEWING", entry.afterValue());
        assertEquals(NOW, entry.at());
    }

    @Test
    @DisplayName("反例：非法清理范围拒绝（业务对象审计历史禁清）")
    void purgeOutOfScopeRejected() throws Exception {
        service.record("A-2", "zhangqm", "REQUIREMENT", "FR-1", null, "created");
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.purge("REQUIREMENT", "FR-1"));
        assertEquals(Reason.PURGE_OUT_OF_SCOPE, failure.reason());
        assertEquals(1, service.entries().size());  // 未清
    }

    @Test
    @DisplayName("正例：合法范围清理（演示数据可清）")
    void purgeDemoAllowed() throws Exception {
        service.record("A-3", "zhangqm", "DEMO_SESSION", "sess-1", null, "created");
        assertEquals(1, service.purge("DEMO_SESSION", "sess-1"));
        assertTrue(service.entries().isEmpty());
    }

    @Test
    @DisplayName("正例：按对象查询（审计与业务读同权限口径）")
    void queryByObject() {
        service.record("A-4", "zhangqm", "CASE", "CASE-1", "DRAFT", "EXECUTED");
        service.record("A-5", "lisi", "CASE", "CASE-2", "DRAFT", "APPROVED");
        assertEquals(1, service.entriesFor("CASE", "CASE-1").size());
        assertEquals(2, service.entries().size());
    }

    @Test
    @DisplayName("反例：五元组缺项拒（operator/objectCode/afterValue null 禁留痕）")
    void missingFieldsRejected() {
        org.junit.jupiter.api.Assertions.assertThrows(NullPointerException.class,
                () -> service.record("A-6", null, "CASE", "CASE-1", null, "x"));
        org.junit.jupiter.api.Assertions.assertThrows(NullPointerException.class,
                () -> service.record("A-7", "zhangqm", "CASE", null, null, "x"));
    }
}
