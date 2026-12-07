package cn.hermitix.pmp.mgmt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.mgmt.RiskService.RejectedException;
import cn.hermitix.pmp.mgmt.RiskService.RejectedException.Reason;
import cn.hermitix.pmp.mgmt.RiskService.Repository;
import cn.hermitix.pmp.mgmt.RiskService.Risk;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RiskServiceTest {
    private final InMemoryRepository repository = new InMemoryRepository();
    private RiskService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, Risk> data = new HashMap<>();
        private final Set<String> archived = new HashSet<>();

        @Override
        public Optional<Risk> find(String code) {
            return Optional.ofNullable(data.get(code));
        }

        @Override
        public void put(Risk risk) {
            data.put(risk.code(), risk);
        }

        @Override
        public List<Risk> risks() {
            return List.copyOf(data.values());
        }

        @Override
        public void markBaselineArchived(String baselineCode) {
            archived.add(baselineCode);
        }

        @Override
        public boolean baselineArchived(String baselineCode) {
            return archived.contains(baselineCode);
        }
    }

    private static final class InMemoryIncidents implements RiskService.IncidentPort {
        private final Map<String, String> bySummary = new HashMap<>();
        private final Set<String> codes = new HashSet<>();

        @Override
        public Optional<String> findBySummary(String summary) {
            return Optional.ofNullable(bySummary.get(summary));
        }

        @Override
        public String open(String code, String summary, String level) {
            if (codes.contains(code)) {
                return code;  // 重复事件幂等：返回原编号
            }
            codes.add(code);
            bySummary.put(summary, code);
            return code;
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        RiskService.ChangeApprovalPort approvals = changeId -> changeId.equals("CR-OK");
        service = new RiskService(repository, approvals, new InMemoryIncidents(),
                Instant.parse("2026-12-07T10:00:00Z"));
        service.register("RK-1", "供应商延期", "P2", "PRJ-RISK", "zhangqm");
    }

    @Test
    @DisplayName("正例：登记→评估→升级值班（联动事件）")
    void registerEvaluateEscalate() throws Exception {
        Risk evaluated = service.evaluate("RK-1", "P1");
        assertEquals("EVALUATED", evaluated.state());
        Risk escalated = service.escalateToOps("RK-1");
        assertEquals("ESCALATED", escalated.state());
        assertEquals("RK-1", escalated.incidentCode());  // 事件编号锚定风险号
    }

    @Test
    @DisplayName("反例：未评估禁升级（NOT_EVALUATED）；重复升级幂等返回原事件")
    void escalateGuards() throws Exception {
        RejectedException notEvaluated = assertThrows(RejectedException.class,
                () -> service.escalateToOps("RK-1"));
        assertEquals(Reason.NOT_EVALUATED, notEvaluated.reason());
        service.evaluate("RK-1", "P1");
        Risk first = service.escalateToOps("RK-1");
        Risk second = service.escalateToOps("RK-1");
        assertEquals(first.incidentCode(), second.incidentCode());  // 幂等
    }

    @Test
    @DisplayName("反例：未审批变更禁归档（CHANGE_NOT_APPROVED——审批闸门前置）；已审批可归档")
    void archiveGate() throws Exception {
        RejectedException notApproved = assertThrows(RejectedException.class,
                () -> service.archiveBaseline("BL-1", "CR-NO"));
        assertEquals(Reason.CHANGE_NOT_APPROVED, notApproved.reason());
        service.archiveBaseline("BL-1", "CR-OK");
        assertTrue(repository.baselineArchived("BL-1"));
        // 幂等：重复归档不再报错
        service.archiveBaseline("BL-1", "CR-OK");
    }
}
