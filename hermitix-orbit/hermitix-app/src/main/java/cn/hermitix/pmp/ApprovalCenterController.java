package cn.hermitix.pmp;

import cn.hermitix.pmp.mgmt.ApprovalCenterService;
import cn.hermitix.pmp.mgmt.ApprovalCenterService.ApprovalResult;
import cn.hermitix.pmp.mgmt.ApprovalCenterService.PendingApproval;
import cn.hermitix.pmp.mgmt.ApprovalCenterService.RejectedException;
import cn.hermitix.pmp.mgmt.ApprovalCenterService.ReleasePort;
import cn.hermitix.pmp.mgmt.AuditService;
import cn.hermitix.pmp.mgmt.RequirementBaselineService;
import cn.hermitix.pmp.release.ReleaseService;
import java.util.LinkedHashMap;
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
    private final InMemoryApprovalAudit auditRepo = new InMemoryApprovalAudit();
    private final ApprovalCenterService service;
    private final AuthController authController;
    /** 项目可见性真源（条目裁剪：非成员不见条目）。 */
    private final OrgController orgController;
    /** M02 授权判定（审批可见性按权限点口径）。 */
    private final AccessController accessController;
    /**
     * 审批待办可见口径（2026-12-08 治理批，**多方案并存待用户决策**）：
     *
     * <ul>
     * <li>{@code union}（默认）＝可见 ＝ 项目成员 ∪ 对该项目有 {@code approval:read} 权限者
     * ——既修「非成员可见他人项目待办」的数据越权，又不切断**非成员审批人**的工作流。</li>
     * <li>{@code member}＝仅项目成员可见（更严；但非成员审批人看不到待办）。</li>
     * </ul>
     * 切换方式：配置 {@code hermitix.access.approval-visibility=union|member}。
     */
    private final String visibilityMode;

    public ApprovalCenterController(AuthController authController, OrgController orgController,
            AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<AuditService.Repository> jpaAudit,
            MgmtController mgmtController, ReleaseController releaseController,
            @org.springframework.beans.factory.annotation.Value(
                    "${hermitix.access.approval-visibility:union}") String visibilityMode) {
        this.authController = authController;
        this.orgController = orgController;
        this.accessController = accessController;
        this.visibilityMode = visibilityMode == null || visibilityMode.isBlank() ? "union" : visibilityMode;
        AuditService.Repository jpaAuditRepo = jpaAudit.getIfAvailable();
        AuditService.Repository auditEffective = jpaAuditRepo != null ? jpaAuditRepo : this.auditRepo;
        // 同源复用三域**生效仓**（2026-12-08 治理批）：原实现私持两份空内存仓（changes/releases），
        // 待办恒空（GET 恒 409）、approve/reject 恒 NOT_FOUND，FR-M28 验收不成立。
        // 现消费 mgmt/release 域服务实际使用的仓（jpa 开启时即持久化真源），
        // 并补 M06 设计基线 PENDING 源（FR-M28 覆盖 M06/M26/M07）。
        RequirementBaselineService.Repository mgmtRepo = mgmtController.mgmtRepository();
        ReleaseService.Repository releaseRepo = releaseController.releaseRepository();
        this.service = new ApprovalCenterService(
                new ApprovalChangeRequests(mgmtRepo),
                new ApprovalReleases(releaseRepo),
                new AuditService(auditEffective),
                new ApprovalDesignBaselines(mgmtRepo));
    }

    /** 变更请求端口适配（读写真源＝mgmt 域生效仓；禁复制状态）。 */
    static final class ApprovalChangeRequests implements ApprovalCenterService.ChangeRequestPort {
        private final RequirementBaselineService.Repository delegate;

        ApprovalChangeRequests(RequirementBaselineService.Repository delegate) {
            this.delegate = delegate;
        }

        @Override
        public List<RequirementBaselineService.ChangeRequest> changeRequests() {
            return delegate.changeRequests();
        }

        @Override
        public void putChangeRequest(RequirementBaselineService.ChangeRequest request) {
            delegate.putChangeRequest(request);
        }
        @Override
        public java.util.Optional<RequirementBaselineService.BaselineSnapshot> findBaseline(
                String baselineCode) {
            return delegate.findBaseline(baselineCode);
        }
    }

    /**
     * 发布放行端口适配（读写真源＝release 域生效仓）。
     *
     * <p>放行/驳回动作转调 {@link ReleaseService} 既有流转（含检查单门禁）——
     * 禁审批中心自行置状态绕过执行证据门禁（FR-M28 审批不替代执行证据）。
     */
    static final class ApprovalReleases implements ApprovalCenterService.ReleasePort {
        private final ReleaseService.Repository delegate;
        private final ReleaseService service;

        ApprovalReleases(ReleaseService.Repository delegate) {
            this.delegate = delegate;
            this.service = new ReleaseService(delegate);
        }

        @Override
        public List<ReleaseService.ReleaseOrder> releases() {
            return delegate.releases();
        }

        @Override
        public void putRelease(ReleaseService.ReleaseOrder order) {
            delegate.putRelease(order);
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

    /** 设计基线端口适配（M06 域生效仓；读写真源不复制）。 */
    static final class ApprovalDesignBaselines implements ApprovalCenterService.DesignBaselinePort {
        private final RequirementBaselineService.Repository delegate;

        ApprovalDesignBaselines(RequirementBaselineService.Repository delegate) {
            this.delegate = delegate;
        }

        @Override
        public List<RequirementBaselineService.DesignBaseline> designBaselines() {
            return delegate.designBaselines();
        }

        @Override
        public void putDesignBaseline(RequirementBaselineService.DesignBaseline baseline) {
            delegate.putDesignBaseline(baseline);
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

    private ResponseEntity<?> forbiddenIfNoPermission(String user, String permissionCode) {
        if (accessController.decide(user, permissionCode).allowed()) {
            return null;
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Map.of("message", "无权限执行该操作"));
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

    /**
     * 单条待办对该账号是否可见（跨项目读＝条目裁剪，不设功能权限点于列表层）。
     *
     * <p>口径（2026-12-08 治理批，多方案并存待用户决策）：
     * <ul>
     * <li>projectCode 为 null ＝**全局对象** → 所有人可见（如设计基线评审，无项目归属）。</li>
     * <li>{@code union} 模式（默认）＝ 项目成员可见 ∪ 对该项目有 {@code approval:read} 权限者可见。</li>
     * <li>{@code member} 模式 ＝ 仅项目成员可见（更严；非成员审批人看不到待办）。</li>
     * </ul>
     */
    private boolean approvalVisible(String user, PendingApproval pending,
            java.util.Set<String> visibleProjects) {
        String projectCode = pending.projectCode();
        if (projectCode == null || projectCode.isBlank()) {
            return true;
        }
        if (visibleProjects.contains(projectCode)) {
            return true;
        }
        if ("member".equals(visibilityMode)) {
            return false;
        }
        return accessController.decide(user, "approval:read", projectCode).allowed();
    }

    @GetMapping
    public ResponseEntity<?> pending(@RequestHeader(value = "Authorization", required = false) String header) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 条目裁剪（2026-12-08 治理批修真实数据越权）：原实现直接取全量待办，
        // 任何登录用户可见**所有项目**的待审批明细（含 projectCode/摘要/申请人）——
        // 与 FR-M28「逐项目鉴权、无权限项目不出现」冲突。
        // 口径：projectCode 为 null ＝全局对象（所有人可见，如设计基线评审）；
        // 非 null ＝仅该项目成员可见。
        java.util.Set<String> visibleProjects = orgController.visibleProjectCodes(user);
        List<PendingApproval> items = service.pending().stream()
                .filter(p -> approvalVisible(user, p, visibleProjects))
                .toList();
        // 允许 null 字段：Map.of 遇 null 值抛 NPE（业务字段缺失被误变成 500——
        // 2026-12-08 治理批暴露），改用 LinkedHashMap 逐项 put（null 原样透出）。
        List<Map<String, Object>> rows = items.stream().map(p -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("source", p.source());
            row.put("code", p.code());
            row.put("kind", p.kind());
            row.put("summary", p.summary());
            row.put("applicant", p.applicant());
            // 项目维度与等待时长（2026-12-08 治理批）：解锁组合总览下钻逐项明细；
            // 无真源者留 null（禁编造——前端按缺值显示「—」）
            row.put("projectCode", p.projectCode());
            row.put("waitingHours", p.waitingHours());
            return row;
        }).toList();
        // 空态语义：列表无待办是正常业务态，返回 200＋空数组（原型 m01-21 空态块）；
        // 409「数据未初始化」是门禁口径误用于运行时 API（2026-12-08 治理批口径修正）。
        return ResponseEntity.ok(Map.of("items", rows, "total", rows.size()));
    }

    @PostMapping("/approve")
    public ResponseEntity<?> approve(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) DecideRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "approval:write");
        if (forbidden != null) {
            return forbidden;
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
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "approval:write");
        if (forbidden != null) {
            return forbidden;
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
