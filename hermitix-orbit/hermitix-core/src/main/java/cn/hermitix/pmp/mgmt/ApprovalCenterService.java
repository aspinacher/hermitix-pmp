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
 *   <li>跨域汇总（三类待审，对应 FR-M28「待办来源覆盖 M06/M26/M07」：
       M06 设计基线 PENDING、M26 变更 CR FILED、M07 发布放行 DRAFT）。</li>
 * </ul>
 */
public final class ApprovalCenterService {
    /**
     * 待审批项（跨域投影；来源域＋对象编号＋类型＋摘要＋发起人＋项目维度＋等待小时）。
     *
     * <p>项目维度（2026-12-08 治理批新增）：解锁组合总览下钻的逐项明细（原型 m01-20 抽屉）——
     * CHANGE 经基线快照反查、RELEASE 直接取；DESIGN 无项目维度真源故留空**不编造**
     * （设计基线记录无 projectCode，加字段需改领域契约＋存量回填，另行批次）。
     *
     * <p>等待小时：CHANGE 用 filedAt、DESIGN 用 submittedAt 派生（now − 提交时刻，整小时）；
     * RELEASE 的 releasedAt 仅在放行后写入（DRAFT 期为 null）故无等待时长真源，留空**不编造**。
     */
    public record PendingApproval(String source, String code, String kind, String summary,
            String applicant, String projectCode, Long waitingHours) {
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

    /**
     * 变更请求端口（mgmt 同源）。
     *
     * <p>基线查询口（2026-12-08 治理批新增）：变更单自身只有 baselineCode，项目维度需经
     * 基线快照反查（BaselineSnapshot.projectCode 是唯一真源）——禁前端二次请求反查
     * （违背「同一只读投影」且脆弱）。基线缺失时返回 empty，项目维度留空**不编造**。
     */
    public interface ChangeRequestPort {
        List<RequirementBaselineService.ChangeRequest> changeRequests();

        void putChangeRequest(RequirementBaselineService.ChangeRequest request);
        /** 按基线编号查基线快照（项目维度反查用；不存在返回 empty）。 */
        Optional<RequirementBaselineService.BaselineSnapshot> findBaseline(String baselineCode);
    }

    /**
     * 发布放行端口（release 同源）。
     *
     * <p>动作转调各域既有流转（禁审批中心自行改状态）：放行必须走发布域 {@code release()}，
     * 由其执行「检查单全确认且零失败项」门禁（FR-M07 未全勾禁放行）；否则审批放行会
     * 绕过执行证据门禁，违反 FR-M28「审批不替代执行证据」与门禁不可跳原则。
     */
    public interface ReleasePort {
        List<cn.hermitix.pmp.release.ReleaseService.ReleaseOrder> releases();

        void putRelease(cn.hermitix.pmp.release.ReleaseService.ReleaseOrder order);

        /**
         * 转调发布域放行（含检查单门禁）。
         *
         * <p>失败以 {@link ReleaseActionFailed}（运行时）回传发布域 Reason——端口方法不抛受检异常，
         * 由 ApprovalCenterService 统一映射为审批 Reason。
         */
        void release(String code, String releaser);

        /** 转调发布域驳回（意见必填由发布域守）。 */
        void reject(String code, String reason, String operator);
    }

    /**
     * 发布域动作失败（运行时；携带发布域 Reason 供审批层映射）。
     */
    public static final class ReleaseActionFailed extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private final cn.hermitix.pmp.release.ReleaseService.RejectedException.Reason reason;

        public ReleaseActionFailed(cn.hermitix.pmp.release.ReleaseService.RejectedException.Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public cn.hermitix.pmp.release.ReleaseService.RejectedException.Reason reason() {
            return reason;
        }
    }

    /**
     * 设计基线端口（M06 同源）——M06 的待审批点＝设计基线 PENDING（原型 m06-08）。
     */
    public interface DesignBaselinePort {
        List<RequirementBaselineService.DesignBaseline> designBaselines();

        void putDesignBaseline(RequirementBaselineService.DesignBaseline baseline);
    }

    private final ChangeRequestPort changeRequests;
    private final ReleasePort releases;
    private final DesignBaselinePort designBaselines;
    private final AuditService audit;
    private final Instant now;

    public ApprovalCenterService(ChangeRequestPort changeRequests, ReleasePort releases,
            AuditService audit) {
        this(changeRequests, releases, audit, Instant.now());
    }

    /**
     * 三源构造（M06 设计基线＋M26 变更＋M07 发布放行；FR-M28 覆盖 M06/M26/M07）。
     */
    public ApprovalCenterService(ChangeRequestPort changeRequests, ReleasePort releases,
            AuditService audit, DesignBaselinePort designBaselines) {
        this(changeRequests, releases, audit, designBaselines, Instant.now());
    }

    public ApprovalCenterService(ChangeRequestPort changeRequests, ReleasePort releases,
            AuditService audit, Instant now) {
        this(changeRequests, releases, audit, null, now);
    }

    /**
     * 三源构造（含可注入时钟）。
     */
    public ApprovalCenterService(ChangeRequestPort changeRequests, ReleasePort releases,
            AuditService audit, DesignBaselinePort designBaselines, Instant now) {
        this.changeRequests = changeRequests;
        this.releases = releases;
        this.designBaselines = designBaselines;
        this.audit = audit;
        this.now = now;
    }
    /**
     * 跨域待审批汇总（只读投影，实时查询不复制）：
     * M06 设计基线 PENDING＋M26 变更 CR FILED＋M07 发布放行 DRAFT。
     */
    public List<PendingApproval> pending() {
        List<PendingApproval> items = new ArrayList<>();
        if (designBaselines != null) {
            for (RequirementBaselineService.DesignBaseline baseline : designBaselines.designBaselines()) {
                if (baseline.status() == RequirementBaselineService.DesignBaselineStatus.PENDING) {
                    items.add(new PendingApproval("DESIGN", baseline.code(), "设计基线评审",
                            baseline.designRef(), baseline.operator(),
                            null, waitingHours(baseline.submittedAt())));
                }
            }
        }
        for (RequirementBaselineService.ChangeRequest cr : changeRequests.changeRequests()) {
            if ("FILED".equals(cr.status())) {
                // 项目维度经基线快照反查（唯一真源）；基线缺失则留空，不编造
                String projectCode = changeRequests.findBaseline(cr.baselineCode())
                        .map(RequirementBaselineService.BaselineSnapshot::projectCode)
                        .orElse(null);
                items.add(new PendingApproval("CHANGE", cr.id(), "变更请求",
                        cr.reason(), cr.applicant(),
                        projectCode, waitingHours(cr.filedAt())));
            }
        }
        for (cn.hermitix.pmp.release.ReleaseService.ReleaseOrder order : releases.releases()) {
            if (order.status() == cn.hermitix.pmp.release.ReleaseService.ReleaseStatus.DRAFT) {
                // 发布单自带 projectCode；等待时长无真源（DRAFT 期无时间戳）故留空
                items.add(new PendingApproval("RELEASE", order.code(), "发布放行",
                        order.version() + " → " + order.environment(), order.releaser(),
                        order.projectCode(), null));
            }
        }
        return List.copyOf(items);
    }

    /**
     * 等待小时（now − 提交时刻，整小时向下取整；提交时刻缺失则无真源，留空）。
     */
    private Long waitingHours(Instant filedAt) {
        if (filedAt == null) {
            return null;
        }
        long seconds = now.getEpochSecond() - filedAt.getEpochSecond();
        return seconds <= 0 ? 0L : seconds / 3600L;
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

    /**
     * 发布域 Reason → 审批 Reason 映射（门禁拒绝对审批方同样可见，不吞领域语义）。
     */
    private static RejectedException.Reason mapReleaseReason(
            cn.hermitix.pmp.release.ReleaseService.RejectedException.Reason reason) {
        return switch (reason) {
            case NOT_FOUND -> RejectedException.Reason.NOT_FOUND;
            case RELEASE_NOT_DRAFT -> RejectedException.Reason.ALREADY_DECIDED;
            default -> RejectedException.Reason.UNSUPPORTED_SOURCE;
        };
    }

    private String approveInternal(String source, String code, String operator)
            throws RejectedException {
        switch (source) {
            case "DESIGN" -> {
                if (designBaselines == null) {
                    throw new RejectedException(RejectedException.Reason.UNSUPPORTED_SOURCE);
                }
                RequirementBaselineService.DesignBaseline baseline = designBaselines.designBaselines()
                        .stream().filter(b -> b.code().equals(code)).findFirst()
                        .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
                if (baseline.status() != RequirementBaselineService.DesignBaselineStatus.PENDING) {
                    throw new RejectedException(RejectedException.Reason.ALREADY_DECIDED);
                }
                designBaselines.putDesignBaseline(new RequirementBaselineService.DesignBaseline(
                        baseline.code(), baseline.designRef(),
                        RequirementBaselineService.DesignBaselineStatus.APPROVED, baseline.submittedAt(),
                        baseline.operator(), null));
            }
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
                // 转调发布域既有流转（含检查单门禁——禁审批中心自行置 RELEASED 绕门禁）
                try {
                    releases.release(code, operator);
                } catch (ReleaseActionFailed failure) {
                    throw new RejectedException(mapReleaseReason(failure.reason()));
                }
            }
            default -> throw new RejectedException(RejectedException.Reason.UNSUPPORTED_SOURCE);
        }
        return audit.record("AUD-APPR-" + code + "-" + now.toEpochMilli(), operator,
                "APPROVAL_" + source, code, null, "APPROVED").id();
    }

    private String rejectInternal(String source, String code, String reason, String operator)
            throws RejectedException {
        switch (source) {
            case "DESIGN" -> {
                if (designBaselines == null) {
                    throw new RejectedException(RejectedException.Reason.UNSUPPORTED_SOURCE);
                }
                RequirementBaselineService.DesignBaseline baseline = designBaselines.designBaselines()
                        .stream().filter(b -> b.code().equals(code)).findFirst()
                        .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
                if (baseline.status() != RequirementBaselineService.DesignBaselineStatus.PENDING) {
                    throw new RejectedException(RejectedException.Reason.ALREADY_DECIDED);
                }
                designBaselines.putDesignBaseline(new RequirementBaselineService.DesignBaseline(
                        baseline.code(), baseline.designRef(),
                        RequirementBaselineService.DesignBaselineStatus.REJECTED, baseline.submittedAt(),
                        baseline.operator(), reason));
            }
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
                // 转调发布域既有驳回（意见必填由发布域守——禁审批中心自行置 REJECTED）
                try {
                    releases.reject(code, reason, operator);
                } catch (ReleaseActionFailed failure) {
                    throw new RejectedException(mapReleaseReason(failure.reason()));
                }
            }
            default -> throw new RejectedException(RejectedException.Reason.UNSUPPORTED_SOURCE);
        }
        return audit.record("AUD-APPR-" + code + "-" + now.toEpochMilli(), operator,
                "APPROVAL_" + source, code, null, "REJECTED: " + reason).id();
    }
}
