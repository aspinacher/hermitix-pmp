package cn.hermitix.pmp.mgmt;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 我的审批中心（QA-14 切片；FR-M28「跨域汇总立项、变更与发布放行的待审批事项，
 * 提供通过／驳回动作，驳回必填意见并留痕」——横切新增，无旧 FP 挂点）。
 *
 * <p>架构口径：**横切聚合只读投影＋动作转发**——不复制各域状态，跨域实时查询各域端口；
 * 动作（通过/驳回）转调各域既有流转；驳回意见经审计域留痕（与 M06 口径一致）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>驳回必填意见（APPROVE_REJECTS_WITHOUT_REASON——跨域复用 M06/QA-02 口径）；</li>
 *   <li>动作留痕（每次通过/驳回经 AuditService 落五元组）；</li>
 *   <li>跨域汇总（三类待审：变更 CR、发布放行 DRAFT；立项无审批态——不在范围，
       立项由 Charter 状态机自管）。</li>
 * </ul>
 */
public final class ApprovalCenterService {
    /** 待审批项（跨域投影；来源域＋对象编号＋类型＋摘要）。 */
    public record PendingApproval(String source, String code, String kind, String summary,
            String applicant) {
    }

    /** 审批动作结果（留痕 id＋动作＋对象）。 */
    public record ApprovalResult(String source, String code, String action, String auditId,
            String operator, Instant at) {
    }

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, REJECT_REQUIRES_REASON, UNSUPPORTED_SOURCE, ALREADY_DECIDED
        }

        private final Reason reason;

        public RejectedException(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    /** 变更请求端口（mgmt 同源）。 */
    public interface ChangeRequestPort {
        List<RequirementBaselineService.ChangeRequest> changeRequests();

        void putChangeRequest(RequirementBaselineService.ChangeRequest request);
    }

    /** 发布放行端口（release 同源）。 */
    public interface ReleasePort {
        List<cn.hermitix.pmp.release.ReleaseService.ReleaseOrder> releases();

        void putRelease(cn.hermitix.pmp.release.ReleaseService.ReleaseOrder order);
    }

    private final ChangeRequestPort changeRequests;
    private final ReleasePort releases;
    private final AuditService audit;
    private final Instant now;

    public ApprovalCenterService(ChangeRequestPort changeRequests, ReleasePort releases,
            AuditService audit) {
        this(changeRequests, releases, audit, Instant.now());
    }

    public ApprovalCenterService(ChangeRequestPort changeRequests, ReleasePort releases,
            AuditService audit, Instant now) {
        this.changeRequests = changeRequests;
        this.releases = releases;
        this.audit = audit;
        this.now = now;
    }
    /**
     * 跨域待审批汇总（只读投影：变更 CR status=FILED；发布放行 DRAFT；实时查询不复制）。
     */
    public List<PendingApproval> pending() {
        List<PendingApproval> items = new ArrayList<>();
        for (RequirementBaselineService.ChangeRequest cr : changeRequests.changeRequests()) {
            if ("FILED".equals(cr.status())) {
                items.add(new PendingApproval("CHANGE", cr.id(), "变更请求",
                        cr.reason(), cr.applicant()));
            }
        }
        for (cn.hermitix.pmp.release.ReleaseService.ReleaseOrder order : releases.releases()) {
            if (order.status() == cn.hermitix.pmp.release.ReleaseService.ReleaseStatus.DRAFT) {
                items.add(new PendingApproval("RELEASE", order.code(), "发布放行",
                        order.version() + " → " + order.environment(), order.releaser()));
            }
        }
        return List.copyOf(items);
    }

    /**
     * 通过（变更 CR：FILED→APPROVED；发布放行：DRAFT→RELEASED；动作留痕）。
     */
    public ApprovalResult approve(String source, String code, String operator)
            throws RejectedException {
        String auditId = approveInternal(source, code, operator);
        return new ApprovalResult(source, code, "APPROVED", auditId, operator, now);
    }

    /**
     * 驳回（反例：必填意见——REJECT_REQUIRES_REASON；意见经审计留痕）。
     */
    public ApprovalResult reject(String source, String code, String reason, String operator)
            throws RejectedException {
        if (reason == null || reason.isBlank()) {
            throw new RejectedException(RejectedException.Reason.REJECT_REQUIRES_REASON);
        }
        String auditId = rejectInternal(source, code, reason, operator);
        return new ApprovalResult(source, code, "REJECTED", auditId, operator, now);
    }

    private String approveInternal(String source, String code, String operator)
            throws RejectedException {
        switch (source) {
            case "CHANGE" -> {
                RequirementBaselineService.ChangeRequest cr = changeRequests.changeRequests()
                        .stream().filter(c -> c.id().equals(code)).findFirst()
                        .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
                if (!"FILED".equals(cr.status())) {
                    throw new RejectedException(RejectedException.Reason.ALREADY_DECIDED);
                }
                changeRequests.putChangeRequest(new RequirementBaselineService.ChangeRequest(
                        cr.id(), cr.baselineCode(), cr.reason(), cr.applicant(), cr.filedAt(),
                        "APPROVED"));
            }
            case "RELEASE" -> {
                cn.hermitix.pmp.release.ReleaseService.ReleaseOrder order = releases.releases()
                        .stream().filter(r -> r.code().equals(code)).findFirst()
                        .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
                if (order.status() != cn.hermitix.pmp.release.ReleaseService.ReleaseStatus.DRAFT) {
                    throw new RejectedException(RejectedException.Reason.ALREADY_DECIDED);
                }
                releases.putRelease(new cn.hermitix.pmp.release.ReleaseService.ReleaseOrder(
                        order.code(), order.version(), order.environment(),
                        cn.hermitix.pmp.release.ReleaseService.ReleaseStatus.RELEASED,
                        order.projectCode(), order.openDefects(), order.releaser(), now));
            }
            default -> throw new RejectedException(RejectedException.Reason.UNSUPPORTED_SOURCE);
        }
        return audit.record("AUD-APPR-" + code + "-" + now.toEpochMilli(), operator,
                "APPROVAL_" + source, code, null, "APPROVED").id();
    }

    private String rejectInternal(String source, String code, String reason, String operator)
            throws RejectedException {
        switch (source) {
            case "CHANGE" -> {
                RequirementBaselineService.ChangeRequest cr = changeRequests.changeRequests()
                        .stream().filter(c -> c.id().equals(code)).findFirst()
                        .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
                if (!"FILED".equals(cr.status())) {
                    throw new RejectedException(RejectedException.Reason.ALREADY_DECIDED);
                }
                changeRequests.putChangeRequest(new RequirementBaselineService.ChangeRequest(
                        cr.id(), cr.baselineCode(), cr.reason(), cr.applicant(), cr.filedAt(),
                        "REJECTED"));
            }
            case "RELEASE" -> {
                cn.hermitix.pmp.release.ReleaseService.ReleaseOrder order = releases.releases()
                        .stream().filter(r -> r.code().equals(code)).findFirst()
                        .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
                if (order.status() != cn.hermitix.pmp.release.ReleaseService.ReleaseStatus.DRAFT) {
                    throw new RejectedException(RejectedException.Reason.ALREADY_DECIDED);
                }
                releases.putRelease(new cn.hermitix.pmp.release.ReleaseService.ReleaseOrder(
                        order.code(), order.version(), order.environment(),
                        cn.hermitix.pmp.release.ReleaseService.ReleaseStatus.REJECTED,
                        order.projectCode(), order.openDefects(), order.releaser(), now));
            }
            default -> throw new RejectedException(RejectedException.Reason.UNSUPPORTED_SOURCE);
        }
        return audit.record("AUD-APPR-" + code + "-" + now.toEpochMilli(), operator,
                "APPROVAL_" + source, code, null, "REJECTED: " + reason).id();
    }
}
