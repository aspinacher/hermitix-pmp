package cn.hermitix.pmp.mgmt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.mgmt.CharterService.Charter;
import cn.hermitix.pmp.mgmt.CharterService.CharterStatus;
import cn.hermitix.pmp.mgmt.CharterService.Influence;
import cn.hermitix.pmp.mgmt.CharterService.Milestone;
import cn.hermitix.pmp.mgmt.CharterService.RejectedException;
import cn.hermitix.pmp.mgmt.CharterService.RejectedException.Reason;
import cn.hermitix.pmp.mgmt.CharterService.Repository;
import cn.hermitix.pmp.mgmt.CharterService.Stakeholder;
import java.math.BigDecimal;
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

class CharterServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final InMemoryRepository repository = new InMemoryRepository();
    private CharterService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, Charter> charters = new LinkedHashMap<>();
        private final Map<String, List<Milestone>> milestones = new LinkedHashMap<>();
        private final Map<String, Stakeholder> stakeholders = new LinkedHashMap<>();

        @Override
        public List<Charter> charters() {
            return List.copyOf(charters.values());
        }

        @Override
        public Optional<Charter> findCharter(String code) {
            return Optional.ofNullable(charters.get(code));
        }

        @Override
        public void putCharter(Charter charter) {
            charters.put(charter.code(), charter);
        }

        @Override
        public List<Milestone> milestones(String charterCode) {
            return List.copyOf(milestones.getOrDefault(charterCode, List.of()));
        }

        @Override
        public void putMilestone(Milestone milestone) {
            List<Milestone> list = milestones.computeIfAbsent(milestone.charterCode(),
                    k -> new ArrayList<>());
            list.removeIf(m -> m.code().equals(milestone.code()));
            list.add(milestone);
        }

        @Override
        public List<Stakeholder> stakeholders(String charterCode) {
            return stakeholders.values().stream()
                    .filter(s -> s.charterCode().equals(charterCode)).toList();
        }

        @Override
        public Optional<Stakeholder> findStakeholder(String id) {
            return Optional.ofNullable(stakeholders.get(id));
        }

        @Override
        public void putStakeholder(Stakeholder stakeholder) {
            stakeholders.put(stakeholder.id(), stakeholder);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        service = new CharterService(repository, NOW);
        service.create("CH-01", "智慧园区一期", "zhangqm");
    }

    @Test
    @DisplayName("正例：创建立项单默认 DRAFT；激活打时刻")
    void createAndActivate() throws Exception {
        assertEquals(CharterStatus.DRAFT,
                repository.findCharter("CH-01").orElseThrow().status());
        Charter activated = service.transition("CH-01", CharterStatus.ACTIVATED);
        assertEquals(CharterStatus.ACTIVATED, activated.status());
        assertNotNull(activated.activatedAt());
    }

    @Test
    @DisplayName("反例：非法跃迁拒绝（DRAFT→CLOSED 直跃拒；CLOSED 终态零出边）")
    void illegalTransitionsRejected() throws Exception {
        RejectedException skip = assertThrows(RejectedException.class,
                () -> service.transition("CH-01", CharterStatus.CLOSED));
        assertEquals(Reason.ILLEGAL_TRANSITION, skip.reason());
        service.transition("CH-01", CharterStatus.ACTIVATED);
        service.transition("CH-01", CharterStatus.CLOSED);
        RejectedException terminal = assertThrows(RejectedException.class,
                () -> service.transition("CH-01", CharterStatus.ACTIVATED));
        assertEquals(Reason.ILLEGAL_TRANSITION, terminal.reason());
    }

    @Test
    @DisplayName("反例：草稿态禁挂需求（激活后才行）")
    void attachRequiresActivated() throws Exception {
        RejectedException draft = assertThrows(RejectedException.class,
                () -> service.attachRequirement("CH-01", "FR-M06"));
        assertEquals(Reason.CHARTER_NOT_ACTIVATED, draft.reason());
        service.transition("CH-01", CharterStatus.ACTIVATED);
        service.attachRequirement("CH-01", "FR-M06");
        assertTrue(service.milestones("CH-01").stream()
                .anyMatch(m -> m.code().equals("REQ:FR-M06")));
    }

    @Test
    @DisplayName("正例：里程碑金额/日期最小集；负金额值对象即拒")
    void milestoneMinimalSet() throws Exception {
        Milestone m = service.createMilestone("MS-1", "CH-01", "需求基线",
                new BigDecimal("100000"), NOW.plusSeconds(86400));
        assertEquals(new BigDecimal("100000"), m.amount());
        assertThrows(IllegalArgumentException.class,
                () -> new Milestone("MS-BAD", "CH-01", "x", new BigDecimal("-1"), NOW));
    }

    @Test
    @DisplayName("反例：被引用干系人禁删；静音≠移除（只停通知不停引用）")
    void referencedStakeholderCannotBeRemoved() throws Exception {
        service.addStakeholder("SH-1", "CH-01", "甲方代表", "决策人",
                Influence.HIGH, "email", true);
        service.addStakeholderReference("SH-1", "NOTICE-01");
        RejectedException referenced = assertThrows(RejectedException.class,
                () -> service.removeStakeholder("SH-1"));
        assertEquals(Reason.REFERENCED_STAKEHOLDER, referenced.reason());
    }

    @Test
    @DisplayName("正反闭环：未引用干系人移除＝停通知留记录（禁物理抹除）")
    void unreferencedStakeholderRemovalKeepsRecord() throws Exception {
        service.addStakeholder("SH-2", "CH-01", "测试代表", "参与人",
                Influence.LOW, "im", true);
        service.removeStakeholder("SH-2");
        Stakeholder after = repository.findStakeholder("SH-2").orElseThrow();
        assertFalse(after.notifyEnabled());
        assertEquals(1, service.stakeholders("CH-01").size());
    }
}
