package cn.hermitix.pmp.mgmt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.mgmt.RequirementBaselineService.BaselineSnapshot;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.RejectedException;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.Requirement;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.RequirementLevel;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.RequirementStatus;
import cn.hermitix.pmp.mgmt.TraceabilityService.ReviewComment;
import cn.hermitix.pmp.mgmt.TraceabilityService.SnapshotDiff;
import cn.hermitix.pmp.mgmt.TraceabilityService.TraceRow;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TraceabilityServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final InMemoryRepository repository = new InMemoryRepository();
    private TraceabilityService service;

    private static final class InMemoryRepository implements TraceabilityService.Repository {
        private final Map<String, Requirement> reqs = new LinkedHashMap<>();
        private final Map<String, BaselineSnapshot> baselines = new LinkedHashMap<>();
        private final List<ReviewComment> comments = new ArrayList<>();

        @Override
        public List<Requirement> requirements() {
            return List.copyOf(reqs.values());
        }

        @Override
        public Optional<BaselineSnapshot> findBaseline(String code) {
            return Optional.ofNullable(baselines.get(code));
        }

        @Override
        public List<BaselineSnapshot> baselines() {
            return List.copyOf(baselines.values());
        }

        @Override
        public List<ReviewComment> comments() {
            return List.copyOf(comments);
        }

        @Override
        public void putComment(ReviewComment comment) {
            comments.removeIf(c -> c.id().equals(comment.id()));
            comments.add(comment);
        }
    }

    @BeforeEach
    void setUp() {
        service = new TraceabilityService(repository, NOW);
        repository.reqs.put("FR-M06", new Requirement("FR-M06", "需求与设计",
                RequirementLevel.P1, RequirementStatus.BASELINED, "zhangqm", NOW,
                Set.of("CASE-01")));
        repository.baselines.put("BL-1", BaselineSnapshot.build("BL-1", "REQ", 1, "PRJ-T", NOW,
                "zhangqm", List.of("FR-M06")));
    }
    
    @Test
    @DisplayName("正例：快照差异计算 added/removed（只读两份，禁改）")
    void diffComputesDelta() throws Exception {
        repository.baselines.put("BL-2", BaselineSnapshot.build("BL-2", "REQ", 2, "PRJ-T", NOW,
                "zhangqm", List.of("FR-M06", "FR-M07")));
        SnapshotDiff diff = service.diff("BL-1", "BL-2");
        assertEquals(List.of("FR-M07"), diff.added());
        assertTrue(diff.removed().isEmpty());
    }

    @Test
    @DisplayName("反例：差异的快照不存在即拒（禁拿空集冒充无差异）")
    void diffRejectsMissingSnapshot() {
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.diff("BL-1", "BL-NO-SUCH"));
        assertEquals(RejectedException.Reason.NOT_FOUND, failure.reason());
    }

    @Test
    @DisplayName("正例：追溯矩阵自证一致（FR-M06 有基线＋引用者）")
    void matrixIsConsistent() {
        List<TraceRow> rows = service.matrix();
        assertEquals(1, rows.size());
        TraceRow row = rows.get(0);
        assertEquals(Set.of("CASE-01"), row.referencedBy());
        assertEquals(Set.of("BL-1"), row.baselineCodes());
        assertTrue(service.consistent());
    }

    @Test
    @DisplayName("反例：追溯缺链即不一致（BASELINED 但零痕迹，禁静默补齐）")
    void matrixMissingLinkIsInconsistent() {
        repository.reqs.put("FR-M09", new Requirement("FR-M09", "测试计划",
                RequirementLevel.P1, RequirementStatus.BASELINED, "lisi", NOW, Set.of()));
        assertFalse(service.consistent());
    }

    @Test
    @DisplayName("正例：评审意见只增不删——resolved 是唯一可变位")
    void commentsAppendOnlyWithResolveFlag() throws Exception {
        service.addComment("C-1", "FR-M06", "REQ", "zhangqm", "口径待确认");
        ReviewComment resolved = service.resolveComment("C-1", true);
        assertTrue(resolved.resolved());
        assertEquals("口径待确认", resolved.content());
        assertEquals(1, service.comments().size());
        RejectedException missing = assertThrows(RejectedException.class,
                () -> service.resolveComment("C-NO", true));
        assertEquals(RejectedException.Reason.NOT_FOUND, missing.reason());
    }
}
