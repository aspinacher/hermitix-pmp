package cn.hermitix.pmp.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.testing.DefectService.Defect;
import cn.hermitix.pmp.testing.DefectService.DefectStatus;
import cn.hermitix.pmp.testing.DefectService.Evidence;
import cn.hermitix.pmp.testing.DefectService.RejectedException;
import cn.hermitix.pmp.testing.DefectService.RejectedException.Reason;
import cn.hermitix.pmp.testing.DefectService.Repository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DefectServiceTest {
    private final InMemoryRepository repository = new InMemoryRepository();
    private DefectService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, Defect> data = new java.util.LinkedHashMap<>();
        private final List<Evidence> evidences = new ArrayList<>();

        @Override
        public Optional<Defect> find(String code) {
            return Optional.ofNullable(data.get(code));
        }

        @Override
        public void put(Defect defect) {
            data.put(defect.code(), defect);
        }

        @Override
        public List<Defect> defects() {
            return List.copyOf(data.values());
        }

        @Override
        public void putEvidence(Evidence evidence) {
            evidences.add(evidence);
        }

        @Override
        public List<Evidence> evidences(String defectCode) {
            return evidences.stream().filter(e -> e.defectCode().equals(defectCode)).toList();
        }
    }

    @BeforeEach
    void setUp() {
        service = new DefectService(repository, Instant.parse("2026-12-07T10:00:00Z"));
    }

    @Test
    @DisplayName("反例：必填校验（title/severity 空拒 MISSING_REQUIRED）；重复编号拒")
    void requiredFieldsValidated() throws Exception {
        RejectedException noTitle = assertThrows(RejectedException.class,
                () -> service.submit("DF-1", "  ", "P1", "PRJ-AP", "zhangqm"));
        assertEquals(Reason.MISSING_REQUIRED, noTitle.reason());
        service.submit("DF-2", "登录失败", "P1", "PRJ-AP", "zhangqm");
        RejectedException dup = assertThrows(RejectedException.class,
                () -> service.submit("DF-2", "重复", "P2", "PRJ-AP", "lisi"));
        assertEquals(Reason.DUPLICATE, dup.reason());
    }

    @Test
    @DisplayName("反例：状态流转单向（OPEN→CLOSED 直跃拒；CLOSED 终态零出边）")
    void illegalTransitionsRejected() throws Exception {
        service.submit("DF-3", "越权", "P2", "PRJ-AP", "zhangqm");
        RejectedException skip = assertThrows(RejectedException.class,
                () -> service.transition("DF-3", DefectStatus.CLOSED));
        assertEquals(Reason.ILLEGAL_TRANSITION, skip.reason());
        service.transition("DF-3", DefectStatus.FIXING);
        service.transition("DF-3", DefectStatus.VERIFYING);
        service.transition("DF-3", DefectStatus.CLOSED);
        RejectedException terminal = assertThrows(RejectedException.class,
                () -> service.transition("DF-3", DefectStatus.FIXING));
        assertEquals(Reason.ILLEGAL_TRANSITION, terminal.reason());
    }

    @Test
    @DisplayName("反例：关闭留验证记录（无证据关闭拒 CLOSE_REQUIRES_EVIDENCE）")
    void closeRequiresEvidence() throws Exception {
        service.submit("DF-4", "需验证", "P2", "PRJ-AP", "zhangqm");
        service.transition("DF-4", DefectStatus.FIXING);
        service.transition("DF-4", DefectStatus.VERIFYING);
        RejectedException noEvidence = assertThrows(RejectedException.class,
                () -> service.close("DF-4", "  "));
        assertEquals(Reason.CLOSE_REQUIRES_EVIDENCE, noEvidence.reason());
        Defect closed = service.close("DF-4", "回归通过，附截图");
        assertEquals("回归通过，附截图", closed.verifyNote());
    }

    @Test
    @DisplayName("正例：一键转缺陷保留来源（sourceCase 锚定）；来源用例空拒")
    void fromCaseKeepsSource() throws Exception {
        RejectedException noSource = assertThrows(RejectedException.class,
                () -> service.fromCase("DF-5", "", "x", "P2", "PRJ-AP", "zhangqm"));
        assertEquals(Reason.SOURCE_CASE_NOT_FOUND, noSource.reason());
        Defect defect = service.fromCase("DF-6", "CASE-9", "从用例转", "P1", "PRJ-AP", "zhangqm");
        assertEquals("CASE-9", defect.sourceCase());  // 来源保留
        assertTrue(defect.linkedCases().contains("CASE-9"));  // 双向关联登记
    }

    @Test
    @DisplayName("正例：证据附件只增不删；分类统计与明细一致（sum=total 恒等）")
    void statsConsistent() throws Exception {
        service.submit("DF-7", "A", "P1", "PRJ-AP", "zhangqm");
        service.submit("DF-8", "B", "P1", "PRJ-AP", "zhangqm");
        service.submit("DF-9", "C", "P2", "PRJ-AP", "lisi");
        service.attach("EV-1", "DF-7", "截图.png", "content-ref-1");
        assertEquals(1, repository.evidences("DF-7").size());
        Map<String, Integer> stats = service.stats();
        assertEquals(2, stats.get("P1"));
        assertEquals(1, stats.get("P2"));
        // 恒等式：sum=3
        assertEquals(3, stats.values().stream().mapToInt(Integer::intValue).sum());
    }
}
