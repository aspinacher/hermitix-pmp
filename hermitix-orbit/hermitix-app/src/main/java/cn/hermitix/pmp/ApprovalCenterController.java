package cn.hermitix.pmp;

import cn.hermitix.pmp.mgmt.ApprovalCenterService;
import cn.hermitix.pmp.mgmt.ApprovalCenterService.ApprovalResult;
import cn.hermitix.pmp.mgmt.ApprovalCenterService.PendingApproval;
import cn.hermitix.pmp.mgmt.ApprovalCenterService.RejectedException;
import cn.hermitix.pmp.mgmt.ApprovalCenterService.ChangeRequestPort;
import cn.hermitix.pmp.mgmt.ApprovalCenterService.ReleasePort;
import cn.hermitix.pmp.mgmt.AuditService;
import cn.hermitix.pmp.mgmt.RequirementBaselineService;
import cn.hermitix.pmp.release.ReleaseService;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 我的审批中心 API（QA-14 切片；FR-M28：跨域汇总＋通过/驳回＋驳回必填意见留痕）。
 */
@RestController
@RequestMapping("/api/v1/mgmt/approvals")
public class ApprovalCenterController {
    private final InMemoryApprovalChanges changes = new InMemoryApprovalChanges();
    private final InMemoryApprovalReleases releases = new InMemoryApprovalReleases();
    private final InMemoryApprovalAudit auditRepo = new InMemoryApprovalAudit();
    private final ApprovalCenterService service;
    private final AuthController authController;

    public ApprovalCenterController(AuthController authController,
            org.springframework.beans.factory.ObjectProvider<AuditService.Repository> jpaAudit) {
        this.authController = authController;
        AuditService.Repository jpaAuditRepo = jpaAudit.getIfAvailable();
        AuditService.Repository auditEffective = jpaAuditRepo != null ? jpaAuditRepo : this.auditRepo;
        this.service = new ApprovalCenterService(this.changes, this.releases,
                new AuditService(auditEffective));
    }

    static final class InMemoryApprovalChanges implements ChangeRequestPort {
        private final List<RequirementBaselineService.ChangeRequest> data = new java.util.ArrayList<>();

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

    static final class InMemoryApprovalReleases implements ReleasePort {
        private final List<ReleaseService.ReleaseOrder> data = new java.util.ArrayList<>();

        @Override
        public List<ReleaseService.ReleaseOrder> releases() {
            return List.copyOf(data);
        }

        @Override
        public void putRelease(ReleaseService.ReleaseOrder order) {
            data.removeIf(r -> r.code().equals(order.code()));
            data.add(order);
        }
    }

    static final class InMemoryApprovalAudit implements AuditService.Repository {
        private final List<AuditService.AuditEntry> data = new java.util.ArrayList<>();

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

    public record DecideRequest(String source, String code, String reason) {
    }

    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", "会话无效或已过期"));
    }

    private ResponseEntity<?> conflict(RejectedException failure) {
        String message = switch (failure.reason()) {
            case REJECT_REQUIRES_REASON -> "驳回必填意见";
            case ALREADY_DECIDED -> "该事项已审批";
            case UNSUPPORTED_SOURCE -> "不支持的审批来源";
            case NOT_FOUND -> "对象不存在";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @GetMapping
    public ResponseEntity<?> pending(@RequestHeader(value = "Authorization", required = false) String header) {
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        List<PendingApproval> items = service.pending();
        List<Map<String, Object>> rows = items.stream().map(p -> Map.<String, Object>of(
                "source", p.source(), "code", p.code(), "kind", p.kind(),
                "summary", p.summary(), "applicant", p.applicant())).toList();
        if (rows.isEmpty()) {  // 规则22⑨
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "待审批事项为空（数据未初始化）"));
        }
        return ResponseEntity.ok(Map.of("items", rows, "total", rows.size()));
    }

    @PostMapping("/approve")
    public ResponseEntity<?> approve(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) DecideRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        if (request == null || request.code() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            ApprovalResult result = service.approve(request.source(), request.code(), user);
            return ResponseEntity.ok(Map.of("source", result.source(), "code", result.code(),
                    "action", result.action(), "auditId", result.auditId()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/reject")
    public ResponseEntity<?> reject(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) DecideRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        if (request == null || request.code() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            ApprovalResult result = service.reject(request.source(), request.code(),
                    request.reason(), user);
            return ResponseEntity.ok(Map.of("source", result.source(), "code", result.code(),
                    "action", result.action(), "auditId", result.auditId()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }
}
