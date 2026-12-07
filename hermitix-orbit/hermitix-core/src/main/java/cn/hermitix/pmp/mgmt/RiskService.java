package cn.hermitix.pmp.mgmt;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 风险与变更领域（QA-17 切片；FR-M26「风险登记、评估、升级与变更审批，并联动值班事件」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>未审批变更禁归档（{@link #archiveBaseline}：关联变更 CR 未 APPROVED 拒——
       CHANGE_NOT_APPROVED，审批闸门前置）；</li>
 *   <li>风险可升级值班（{@link #escalateToOps}：风险升级产生值班事件——等级映射</li>
 *       P1 风险→P1 事件）；</li>
 *   <li>重复事件幂等（同风险重复升级返回原事件编号，不产生第二条——「重投幂等」口径跨域复用）。</li>
 * </ul>
 */
public final class RiskService {
    /** 风险记录（登记→评估→可升级值班）。 */
    public record Risk(String code, String title, String level, String state,
            String projectCode, String incidentCode, String owner, Instant at) {
    }

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, DUPLICATE, CHANGE_NOT_APPROVED, ALREADY_ESCALATED,
            NOT_EVALUATED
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

    /** 变更审批查询端口（FR-M28 审批中心同源）。 */
    public interface ChangeApprovalPort {
        boolean approved(String changeId);
    }

    /** 值班事件端口（QA-11 OpsService 同源——事件创建+幂等查询）。 */
    public interface IncidentPort {
        Optional<String> findBySummary(String summary);

        String open(String code, String summary, String level);
    }

    /** 存储端口。 */
    public interface Repository {
        Optional<Risk> find(String code);

        void put(Risk risk);

        List<Risk> risks();

        /** 基线归档记录（变更闸门锚点）。 */
        void markBaselineArchived(String baselineCode);

        boolean baselineArchived(String baselineCode);
    }

    private final Repository repository;
    private final ChangeApprovalPort changeApprovals;
    private final IncidentPort incidents;
    private final Instant now;

    public RiskService(Repository repository, ChangeApprovalPort changeApprovals,
            IncidentPort incidents) {
        this(repository, changeApprovals, incidents, Instant.now());
    }

    public RiskService(Repository repository, ChangeApprovalPort changeApprovals,
            IncidentPort incidents, Instant now) {
        this.repository = repository;
        this.changeApprovals = changeApprovals;
        this.incidents = incidents;
        this.now = now;
    }
    /** 风险登记（编号唯一）。 */
    public Risk register(String code, String title, String level, String projectCode,
            String owner) throws RejectedException {
        if (repository.find(code).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        Risk risk = new Risk(code, title, level, "REGISTERED", projectCode, null, owner, now);
        repository.put(risk);
        return risk;
    }

    /** 风险评估（REGISTERED→EVALUATED；评估后才能升级值班）。 */
    public Risk evaluate(String code, String level) throws RejectedException {
        Risk current = repository.find(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (!current.state().equals("REGISTERED")) {
            throw new RejectedException(RejectedException.Reason.ALREADY_ESCALATED);
        }
        Risk evaluated = new Risk(current.code(), current.title(), level, "EVALUATED",
                current.projectCode(), null, current.owner(), now);
        repository.put(evaluated);
        return evaluated;
    }

    /**
     * 风险升级值班（反例：未评估拒 NOT_EVALUATED；重复升级幂等返回原事件编号）。
     */
    public Risk escalateToOps(String code) throws RejectedException {
        Risk current = repository.find(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (!current.state().equals("EVALUATED")) {
            if (current.state().equals("ESCALATED") && current.incidentCode() != null) {
                return current;  // 重复升级幂等：返回原事件
            }
            throw new RejectedException(RejectedException.Reason.NOT_EVALUATED);
        }
        // 联动值班事件（事件编号以风险号命名——天然幂等键）
        String incidentCode = incidents.open(code, "风险升级：" + current.title(), current.level());
        Risk escalated = new Risk(current.code(), current.title(), current.level(),
                "ESCALATED", current.projectCode(), incidentCode, current.owner(), now);
        repository.put(escalated);
        return escalated;
    }

    /**
     * 基线归档（反例：关联变更未审批禁归档——CHANGE_NOT_APPROVED，审批闸门前置）。
     */
    public void archiveBaseline(String baselineCode, String changeId) throws RejectedException {
        if (repository.baselineArchived(baselineCode)) {
            return;  // 幂等
        }
        if (!changeApprovals.approved(changeId)) {
            throw new RejectedException(RejectedException.Reason.CHANGE_NOT_APPROVED);
        }
        repository.markBaselineArchived(baselineCode);
    }

    /** 风险列表。 */
    public List<Risk> risks() {
        return List.copyOf(repository.risks());
    }
}
