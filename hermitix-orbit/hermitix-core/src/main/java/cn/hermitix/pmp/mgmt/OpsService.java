package cn.hermitix.pmp.mgmt;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 运维值班领域（QA-11 切片；FR-M17「资源、资源池字典、编排动作、诊断规则、值班事件与通知」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>操作留痕（{@link #runAction} 每次编排动作落审计五元组——审计与业务不混写，
       经 {@link AuditService} 留痕）；</li>
 *   <li>同优先级诊断规则冲突拒绝（{@link #addRule}：同优先级同匹配条件拒——
       RULE_CONFLICT，禁静默覆盖）；</li>
 *   <li>事件可分派和升级（{@link #dispatch}/{@link #escalate}：状态机 OPENED→DISPATCHED
       →RESOLVED；升级只升不降——等级单调）。</li>
 * </ul>
 */
public final class OpsService {
    /** 诊断规则（匹配条件→动作；同优先级同条件冲突拒绝）。 */
    public record DiagRule(String code, String condition, int priority, String action,
            String author, Instant at) {
    }

    /** 值班事件（状态机 OPENED→DISPATCHED→RESOLVED；等级只升不降）。 */
    public record Incident(String code, String summary, String level, String state,
            String assignee, Instant at) {
    }

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, DUPLICATE, RULE_CONFLICT, ILLEGAL_TRANSITION, LEVEL_DOWNGRADE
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

    /** 资源池字典（池名→资源编号集）。 */
    public interface Repository {
        List<DiagRule> rules();

        void putRule(DiagRule rule);

        List<String> pool(String poolName);

        void putPool(String poolName, List<String> resourceCodes);

        List<Incident> incidents();

        void putIncident(Incident incident);
    }

    private final Repository repository;
    private final AuditService audit;
    private final Instant now;

    public OpsService(Repository repository, AuditService audit) {
        this(repository, audit, Instant.now());
    }

    public OpsService(Repository repository, AuditService audit, Instant now) {
        this.repository = repository;
        this.audit = audit;
        this.now = now;
    }
    /**
     * 新增诊断规则（反例：同优先级同匹配条件冲突拒绝——RULE_CONFLICT 禁静默覆盖）。
     */
    public DiagRule addRule(String code, String condition, int priority, String action,
            String author) throws RejectedException {
        boolean conflict = repository.rules().stream()
                .anyMatch(r -> r.priority() == priority && r.condition().equals(condition));
        if (conflict) {
            throw new RejectedException(RejectedException.Reason.RULE_CONFLICT);
        }
        if (repository.rules().stream().anyMatch(r -> r.code().equals(code))) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        DiagRule rule = new DiagRule(code, condition, priority, action, author, now);
        repository.putRule(rule);
        return rule;
    }

    /**
     * 资源池字典（池名→资源编号集；字典语义＝受控词汇，禁重复资源）。
     */
    public List<String> definePool(String poolName, List<String> resourceCodes) {
        Set<String> distinct = new LinkedHashSet<>(resourceCodes);
        repository.putPool(poolName, List.copyOf(distinct));
        return repository.pool(poolName);
    }

    /**
     * 编排动作（操作留痕——每次动作经 AuditService 落五元组；动作＝资源池中资源执行）。
     */
    public void runAction(String poolName, String resourceCode, String action,
            String operator) throws RejectedException {
        List<String> resources = repository.pool(poolName);
        if (!resources.contains(resourceCode)) {
            throw new RejectedException(RejectedException.Reason.NOT_FOUND);
        }
        // 操作留痕（审计与业务不混写——经 AuditService）
        audit.record("AUD-" + poolName + "-" + resourceCode + "-" + now.toEpochMilli(),
                operator, "OPS_" + poolName, resourceCode, null, action);
    }

    /**
     * 值班事件：创建（OPENED）。
     */
    public Incident openIncident(String code, String summary, String level)
            throws RejectedException {
        if (repository.incidents().stream().anyMatch(i -> i.code().equals(code))) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        Incident incident = new Incident(code, summary, level, "OPENED", null, now);
        repository.putIncident(incident);
        return incident;
    }

    /**
     * 值班事件：分派（OPENED→DISPATCHED；反例：非法跃迁拒）。
     */
    public Incident dispatch(String code, String assignee) throws RejectedException {
        Incident current = repository.incidents().stream()
                .filter(i -> i.code().equals(code)).findFirst()
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (!current.state().equals("OPENED")) {
            throw new RejectedException(RejectedException.Reason.ILLEGAL_TRANSITION);
        }
        Incident next = new Incident(current.code(), current.summary(), current.level(),
                "DISPATCHED", assignee, now);
        repository.putIncident(next);
        return next;
    }

    /**
     * 值班事件：升级（等级只升不降——P3→P1 合法，P3→P4 拒 LEVEL_DOWNGRADE）。
     */
    public Incident escalate(String code, String newLevel) throws RejectedException {
        Incident current = repository.incidents().stream()
                .filter(i -> i.code().equals(code)).findFirst()
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        // 等级序：P1（最高）> P2 > P3 > P4
        int currentRank = rankOf(current.level());
        int newRank = rankOf(newLevel);
        if (newRank > currentRank) {
            throw new RejectedException(RejectedException.Reason.LEVEL_DOWNGRADE);
        }
        Incident next = new Incident(current.code(), current.summary(), newLevel,
                current.state(), current.assignee(), now);
        repository.putIncident(next);
        return next;
    }

    private int rankOf(String level) {
        return switch (level) {
            case "P1" -> 1;
            case "P2" -> 2;
            case "P3" -> 3;
            case "P4" -> 4;
            default -> throw new IllegalArgumentException("非法等级: " + level);
        };
    }

    /** 事件列表。 */
    public List<Incident> incidents() {
        return List.copyOf(repository.incidents());
    }

    /** 规则列表。 */
    public List<DiagRule> rules() {
        return List.copyOf(repository.rules());
    }
}
