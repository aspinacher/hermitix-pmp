package cn.hermitix.pmp.mgmt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.mgmt.RequirementBaselineService.BaselineSnapshot;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.BaselineStatus;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.ChangeRequest;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.DesignBaseline;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.DesignBaselineStatus;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.RejectedException;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.RejectedException.Reason;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.Repository;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.Requirement;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.RequirementLevel;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.RequirementStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * RequirementBaselineService 正反案例（FR-M06 五反例逐条机器化）。
 *
 * <p>反例：① 非法跃迁拒绝（状态机边界）；② 被引用需求禁删；
 * ③ 基线后变更留痕（禁直接改快照，只走变更单）；
 * ④ 已基线对象（设计基线）非 PENDING 驳回/禁改按规则拒绝；
 * ⑤ 基线快照只读（items/hash 冻结无写端口）。
 */
class RequirementBaselineServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final InMemoryRepository repository = new InMemoryRepository();
    private RequirementBaselineService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, Requirement> reqs = new LinkedHashMap<>();
        private final Map<String, BaselineSnapshot> baselines = new LinkedHashMap<>();
        private final List<ChangeRequest> crs = new ArrayList<>();
        private final Map<String, DesignBaseline> dsns = new LinkedHashMap<>();

        @Override
        public List<Requirement> requirements() {
            return List.copyOf(reqs.values());
        }

        @Override
        public Optional<Requirement> findRequirement(String code) {
            return Optional.ofNullable(reqs.get(code));
        }

        @Override
        public void putRequirement(Requirement requirement) {
            reqs.put(requirement.code(), requirement);
        }

        @Override
        public List<BaselineSnapshot> baselines() {
            return List.copyOf(baselines.values());
        }

        @Override
        public Optional<BaselineSnapshot> findBaseline(String code) {
            return Optional.ofNullable(baselines.get(code));
        }

        @Override
        public void putBaseline(BaselineSnapshot snapshot) {
            baselines.put(snapshot.baselineCode(), snapshot);
        }

        @Override
        public List<ChangeRequest> changeRequests() {
            return List.copyOf(crs);
        }

        @Override
        public void putChangeRequest(ChangeRequest request) {
            crs.add(request);
        }

        @Override
        public List<DesignBaseline> designBaselines() {
            return List.copyOf(dsns.values());
        }

        @Override
        public Optional<DesignBaseline> findDesignBaseline(String code) {
            return Optional.ofNullable(dsns.get(code));
        }

        @Override
        public void putDesignBaseline(DesignBaseline baseline) {
            dsns.put(baseline.code(), baseline);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        service = new RequirementBaselineService(repository, NOW);
        service.createRequirement("FR-M06", "需求与设计", RequirementLevel.P1, "zhangqm");
    }

    @Test
    @DisplayName("正例：新建需求默认 DRAFT")
    void createDefaultsToDraft() {
        Requirement r = repository.findRequirement("FR-M06").orElseThrow();
        assertEquals(RequirementStatus.DRAFT, r.status());
        assertEquals(RequirementLevel.P1, r.level());
        assertFalse(r.isReferenced());
    }

    @Test
    @DisplayName("反例①：非法跃迁拒绝（DRAFT→BASELINED 直跃拒；BASELINED 终态零出边）")
    void illegalTransitionsRejected() throws Exception {
        RejectedException skip = assertThrows(RejectedException.class,
                () -> service.transition("FR-M06", RequirementStatus.BASELINED));
        assertEquals(Reason.ILLEGAL_TRANSITION, skip.reason());
        service.transition("FR-M06", RequirementStatus.REVIEWING);
        service.transition("FR-M06", RequirementStatus.BASELINED);
        RejectedException terminal = assertThrows(RejectedException.class,
                () -> service.transition("FR-M06", RequirementStatus.REVIEWING));
        assertEquals(Reason.ILLEGAL_TRANSITION, terminal.reason());
    }

    @Test
    @DisplayName("正例：合法路径 DRAFT→REVIEWING→BASELINED")
    void legalPathWorks() throws Exception {
        assertEquals(RequirementStatus.REVIEWING,
                service.transition("FR-M06", RequirementStatus.REVIEWING).status());
        assertEquals(RequirementStatus.BASELINED,
                service.transition("FR-M06", RequirementStatus.BASELINED).status());
    }

    @Test
    @DisplayName("反例②：被引用需求禁删；未引用删除即归档（禁物理抹除）")
    void referencedRequirementCannotBeDeleted() throws Exception {
        service.addReference("FR-M06", "CASE-01");
        RejectedException referenced = assertThrows(RejectedException.class,
                () -> service.deleteRequirement("FR-M06"));
        assertEquals(Reason.REFERENCED_REQUIREMENT, referenced.reason());
    }

    @Test
    @DisplayName("正例：未引用需求可删（删除＝归档，留档可追）")
    void unreferencedRequirementCanBeDeleted() throws Exception {
        service.deleteRequirement("FR-M06");
        assertEquals(RequirementStatus.ARCHIVED,
                repository.findRequirement("FR-M06").orElseThrow().status());
    }

    @Test
    @DisplayName("反例③⑤：基线快照冻结只读；基线后变更只能走变更单留痕")
    void baselineSnapshotImmutableAndChangeRequestRequired() throws Exception {
        service.transition("FR-M06", RequirementStatus.REVIEWING);
        BaselineSnapshot snap = service.createBaseline("BL-REQ-1", "REQ", "PRJ-BL",
                List.of("FR-M06"), "zhangqm");
        assertNotNull(snap.contentHash());
        BaselineSnapshot again = repository.findBaseline("BL-REQ-1").orElseThrow();
        assertEquals(snap.items(), again.items());
        assertEquals(snap.contentHash(), again.contentHash());
        service.createRequirement("FR-M07", "发布与验收", RequirementLevel.P2, "lisi");
        service.transition("FR-M07", RequirementStatus.REVIEWING);
        BaselineSnapshot v2 = service.createBaseline("BL-REQ-2", "REQ", "PRJ-BL",
                List.of("FR-M07"), "lisi");
        assertEquals(2, v2.version());
        ChangeRequest cr = service.fileChangeRequest("BL-REQ-1", "范围调整", "wangwu");
        assertEquals("CR-BL-REQ-1-1", cr.id());
        assertEquals("FILED", cr.status());  // 原型 m07-05「待审批」口径统一（禁与审批中心 FILED 判定分叉）
        assertEquals(1, service.changeRequests().size());
        RejectedException orphan = assertThrows(RejectedException.class,
                () -> service.fileChangeRequest("BL-NO-SUCH", "x", "wangwu"));
        assertEquals(Reason.NOT_FOUND, orphan.reason());
    }

    @Test
    @DisplayName("反例④：设计基线已批准后禁改（非 PENDING 一律拒绝）")
    void designBaselineTerminalStateRejected() throws Exception {
        service.submitDesignBaseline("DBL-1", "DSN-M06-01", "zhangqm");
        DesignBaseline approved = service.reviewDesignBaseline("DBL-1", true, null, "lisi");
        assertEquals(DesignBaselineStatus.APPROVED, approved.status());
        RejectedException again = assertThrows(RejectedException.class,
                () -> service.reviewDesignBaseline("DBL-1", false, "改主意", "lisi"));
        assertEquals(Reason.DESIGN_BASELINE_NOT_PENDING, again.reason());
    }

    @Test
    @DisplayName("反例④：设计基线驳回必填原因（空原因拒且状态不变）")
    void designBaselineRejectRequiresReason() throws Exception {
        service.submitDesignBaseline("DBL-2", "DSN-M06-02", "zhangqm");
        assertThrows(RejectedException.class,
                () -> service.reviewDesignBaseline("DBL-2", false, "  ", "lisi"));
        assertEquals(DesignBaselineStatus.PENDING,
                repository.findDesignBaseline("DBL-2").orElseThrow().status());
    }

    @Test
    @DisplayName("正例：设计基线合法流转 PENDING→REJECTED（带原因）")
    void designBaselineRejectWithReasonWorks() throws Exception {
        service.submitDesignBaseline("DBL-3", "DSN-M06-03", "zhangqm");
        DesignBaseline rejected = service.reviewDesignBaseline("DBL-3", false, "缺验收口径", "lisi");
        assertEquals(DesignBaselineStatus.REJECTED, rejected.status());
        assertEquals("缺验收口径", rejected.rejectReason());
    }}
