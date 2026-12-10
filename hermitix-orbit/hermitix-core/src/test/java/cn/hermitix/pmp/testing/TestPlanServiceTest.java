package cn.hermitix.pmp.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.testing.CaseService.ExecutionVerdict;
import cn.hermitix.pmp.testing.TestPlanService.PlanProgress;
import cn.hermitix.pmp.testing.TestPlanService.PlanStatus;
import cn.hermitix.pmp.testing.TestPlanService.PlanExecution;
import cn.hermitix.pmp.testing.TestPlanService.RejectedException;
import cn.hermitix.pmp.testing.TestPlanService.RejectedException.Reason;
import cn.hermitix.pmp.testing.TestPlanService.Repository;
import cn.hermitix.pmp.testing.TestPlanService.TestPlan;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TestPlanServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final InMemoryRepository repository = new InMemoryRepository();
    private TestPlanService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, TestPlan> plans = new LinkedHashMap<>();
        private final Map<String, List<PlanExecution>> executions = new LinkedHashMap<>();

        @Override
        public List<TestPlan> plans() {
            return List.copyOf(plans.values());
        }

        @Override
        public Optional<TestPlan> findPlan(String code) {
            return Optional.ofNullable(plans.get(code));
        }

        @Override
        public void putPlan(TestPlan plan) {
            plans.put(plan.code(), plan);
        }

        @Override
        public List<PlanExecution> executions(String planCode) {
            return List.copyOf(executions.getOrDefault(planCode, List.of()));
        }

        @Override
        public void putExecution(PlanExecution record) {
            executions.computeIfAbsent(record.planCode(), k -> new ArrayList<>()).add(record);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        service = new TestPlanService(repository, NOW);
        service.create("TP-1", "回归计划", "zhangqm", "PRJ-AP");
        service.transition("TP-1", PlanStatus.ACTIVE);
        service.attachCase("TP-1", "CASE-01");
        service.attachCase("TP-1", "CASE-02");
    }

    @Test
    @DisplayName("正例：创建草稿→激活→挂用例")
    void createAndActivate() throws Exception {
        assertEquals(PlanStatus.ACTIVE,
                repository.findPlan("TP-1").orElseThrow().status());
        assertEquals(2, repository.findPlan("TP-1").orElseThrow().caseCodes().size());
    }

    @Test
    @DisplayName("反例：草稿态禁挂用例（PLAN_NOT_ACTIVATED，同 M06 立项单口径）")
    void draftPlanCannotAttach() throws Exception {
        service.create("TP-D", "草稿计划", "zhangqm", "PRJ-AP");
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.attachCase("TP-D", "CASE-01"));
        assertEquals(Reason.PLAN_NOT_ACTIVATED, failure.reason());
    }

    @Test
    @DisplayName("反例：非法跃迁拒绝（草稿→归档直跃拒；归档零出边）")
    void illegalTransitionsRejected() throws Exception {
        service.create("TP-X", "直跃", "zhangqm", "PRJ-AP");
        RejectedException skip = assertThrows(RejectedException.class,
                () -> service.transition("TP-X", PlanStatus.ARCHIVED));
        assertEquals(Reason.ILLEGAL_TRANSITION, skip.reason());
        RejectedException notFound = assertThrows(RejectedException.class,
                () -> service.transition("TP-NO", PlanStatus.ACTIVE));
        assertEquals(Reason.NOT_FOUND, notFound.reason());
    }

    @Test
    @DisplayName("反例：进度按执行回执实算（禁手工填——进度与实际记录一致）")
    void progressFromActualRecords() throws Exception {
        service.recordExecution("EX-1", "TP-1", "CASE-01",
                ExecutionVerdict.PASSED, "zhangqm");
        PlanProgress p = service.progress("TP-1");
        assertEquals(2, p.totalCases());
        assertEquals(1, p.executedCases());  // 只有 CASE-01 有回执
        assertFalse(p.allExecuted());
        service.recordExecution("EX-2", "TP-1", "CASE-02",
                ExecutionVerdict.FAILED, "lisi");
        PlanProgress p2 = service.progress("TP-1");
        assertEquals(2, p2.executedCases());
        assertTrue(p2.allExecuted());
        assertEquals(1, p2.failed());
    }

    @Test
    @DisplayName("反例：无执行证据不得显示已完成（NO_EVIDENCE_FOR_COMPLETE）")
    void completeRequiresEvidence() throws Exception {
        // 零回执
        RejectedException noEvidence = assertThrows(RejectedException.class,
                () -> service.complete("TP-1"));
        assertEquals(Reason.NO_EVIDENCE_FOR_COMPLETE, noEvidence.reason());
        // 部分回执仍拒
        service.recordExecution("EX-1", "TP-1", "CASE-01",
                ExecutionVerdict.PASSED, "zhangqm");
        RejectedException partial = assertThrows(RejectedException.class,
                () -> service.complete("TP-1"));
        assertEquals(Reason.NO_EVIDENCE_FOR_COMPLETE, partial.reason());
        // 全回执后完成
        service.recordExecution("EX-2", "TP-1", "CASE-02",
                ExecutionVerdict.FAILED, "lisi");
        assertEquals(PlanStatus.ARCHIVED, service.complete("TP-1").status());
        // 已归档禁再执行（激活态才可记）
        RejectedException archived = assertThrows(RejectedException.class,
                () -> service.recordExecution("EX-3", "TP-1", "CASE-01",
                        ExecutionVerdict.PASSED, "zhangqm"));
        assertEquals(Reason.PLAN_NOT_ACTIVATED, archived.reason());
    }

    @Test
    @DisplayName("反例：计划外用例禁入执行（CASE_NOT_IN_PLAN——禁混入进度）")
    void outOfPlanCaseRejected() {
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.recordExecution("EX-9", "TP-1", "CASE-99",
                        ExecutionVerdict.PASSED, "zhangqm"));
        assertEquals(Reason.CASE_NOT_IN_PLAN, failure.reason());
    }
}
