package cn.hermitix.pmp.mgmt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.mgmt.ApprovalCenterService.ApprovalResult;
import cn.hermitix.pmp.mgmt.ApprovalCenterService.PendingApproval;
import cn.hermitix.pmp.mgmt.ApprovalCenterService.RejectedException;
import cn.hermitix.pmp.mgmt.ApprovalCenterService.RejectedException.Reason;
import cn.hermitix.pmp.release.ReleaseService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ApprovalCenterServiceTest {
    private final InMemoryChanges changes = new InMemoryChanges();
    private final InMemoryReleases releases = new InMemoryReleases();
    private final InMemoryAuditRepository auditRepo = new InMemoryAuditRepository();
    private ApprovalCenterService service;

    private static final class InMemoryChanges implements ApprovalCenterService.ChangeRequestPort {
        private final List<RequirementBaselineService.ChangeRequest> data = new ArrayList<>();

        @Override
        public List<RequirementBaselineService.ChangeRequest> changeRequests() {
            return List.copyOf(data);
        }

        @Override
        public void putChangeRequest(RequirementBaselineService.ChangeRequest request) {
            data.removeIf(c -> c.id().equals(request.id()));
            data.add(request);
        }
    }

    private static final class InMemoryReleases implements ApprovalCenterService.ReleasePort {
        private final List<ReleaseService.ReleaseOrder> data = new ArrayList<>();
        /** 转调真实发布域流转（与生产适配器同语义——含检查单门禁）。 */
        private final ReleaseService service = new ReleaseService(new ReleaseService.Repository() {
            @Override
            public List<ReleaseService.ReleaseOrder> releases() {
                return List.copyOf(data);
            }

            @Override
            public java.util.Optional<ReleaseService.ReleaseOrder> findRelease(String code) {
                return data.stream().filter(r -> r.code().equals(code)).findFirst();
            }

            @Override
            public void putRelease(ReleaseService.ReleaseOrder order) {
                data.removeIf(r -> r.code().equals(order.code()));
                data.add(order);
            }

            @Override
            public java.util.Optional<ReleaseService.CheckSheet> findSheet(String releaseCode) {
                return java.util.Optional.empty();
            }

            @Override
            public void putSheet(ReleaseService.CheckSheet sheet) {
            }

            @Override
            public List<ReleaseService.Acceptance> acceptances(String releaseCode) {
                return List.of();
            }

            @Override
            public void putAcceptance(ReleaseService.Acceptance acceptance) {
            }

            @Override
            public java.util.Optional<ReleaseService.Acceptance> findAcceptance(String code) {
                return java.util.Optional.empty();
            }

            @Override
            public List<String> retrospectives(String releaseCode) {
                return List.of();
            }

            @Override
            public void putRetrospective(String releaseCode, String retroCode) {
            }
        });

        @Override
        public List<ReleaseService.ReleaseOrder> releases() {
            return List.copyOf(data);
        }

        @Override
        public void putRelease(ReleaseService.ReleaseOrder order) {
            data.removeIf(r -> r.code().equals(order.code()));
            data.add(order);
        }

        @Override
        public void release(String code, String releaser) {
            try {
                service.release(code, releaser);
            } catch (ReleaseService.RejectedException failure) {
                throw new ApprovalCenterService.ReleaseActionFailed(failure.reason());
            }
        }

        @Override
        public void reject(String code, String reason, String operator) {
            try {
                service.reject(code, reason, operator);
            } catch (ReleaseService.RejectedException failure) {
                throw new ApprovalCenterService.ReleaseActionFailed(failure.reason());
            }
        }
    }

    private static final class InMemoryAuditRepository implements AuditService.Repository {
        private final List<AuditService.AuditEntry> data = new ArrayList<>();

        @Override
        public List<AuditService.AuditEntry> entries() {
            return List.copyOf(data);
        }

        @Override
        public void put(AuditService.AuditEntry entry) {
            data.add(entry);
        }

        @Override
        public int purgeByObject(String objectType, String objectCode) {
            return 0;
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        changes.data.add(new RequirementBaselineService.ChangeRequest("CR-1", "BL-1",
                "口径变更", "zhangqm", Instant.parse("2026-12-07T09:00:00Z"), "FILED"));
        releases.data.add(new ReleaseService.ReleaseOrder("REL-1", "v1.0.0", "test",
                ReleaseService.ReleaseStatus.DRAFT, "PRJ-A", Set.of(), "zhangqm", null));
        service = new ApprovalCenterService(changes, releases, new AuditService(auditRepo),
                Instant.parse("2026-12-07T10:00:00Z"));
    }

    @Test
    @DisplayName("正例：跨域待审批汇总（变更 CR＋发布放行 DRAFT 实时投影不复制）")
    void pendingAcrossDomains() {
        List<PendingApproval> items = service.pending();
        assertEquals(2, items.size());
        assertTrue(items.stream().anyMatch(p -> p.source().equals("CHANGE")
                && p.code().equals("CR-1")));
        assertTrue(items.stream().anyMatch(p -> p.source().equals("RELEASE")
                && p.code().equals("REL-1")));
    }

    @Test
    @DisplayName("反例：驳回必填意见（REJECT_REQUIRES_REASON——跨域复用 M06 口径）")
    void rejectRequiresReason() {
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.reject("CHANGE", "CR-1", "  ", "lisi"));
        assertEquals(Reason.REJECT_REQUIRES_REASON, failure.reason());
    }

    @Test
    @DisplayName("正反闭环：变更通过（FILED→APPROVED 留痕）→发布驳回（DRAFT→REJECTED 留痕）→已决禁再批")
    void approveAndRejectWithAudit() throws Exception {
        ApprovalResult approved = service.approve("CHANGE", "CR-1", "lisi");
        assertEquals("APPROVED", approved.action());
        assertEquals(1, auditRepo.data.size());  // 留痕
        // 已决禁再批
        RejectedException decided = assertThrows(RejectedException.class,
                () -> service.approve("CHANGE", "CR-1", "lisi"));
        assertEquals(Reason.ALREADY_DECIDED, decided.reason());
        // 发布驳回（必填意见）
        ApprovalResult rejected = service.reject("RELEASE", "REL-1", "缺检查单", "lisi");
        assertEquals("REJECTED", rejected.action());
        assertEquals("REJECTED: 缺检查单", auditRepo.data.get(1).afterValue());
        assertEquals(ReleaseService.ReleaseStatus.REJECTED,
                releases.releases().get(0).status());
        // 待审批清空
        assertTrue(service.pending().isEmpty());
    }
}
