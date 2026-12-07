package cn.hermitix.pmp.access;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 访问策略与违例留痕（QA-19 切片；FR-M29「统一维护访问策略档（时间窗口／IP 段／
 * 频次限制／角色排除，效果含允许／拒绝／二次认证），受保护请求按策略判定执行，
 * 并留存策略命中记录」——横切新增）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>策略命中留痕与审计分轨不混写（{@link HitRecord} 独立仓——禁与 AuditService 混写）；</li>
 *   <li>判定执行（{@link #evaluate}：时间窗口外拒/IP 段外拒/频次超限拒/角色排除拒；
       全过→ALLOW，任一二次认证规则命中→MFA_REQUIRED）；</li>
 *   <li>频次限制（窗口内命中次数计数——超限 REJECT）；</li>
 *   <li>策略变更按批准时效生效（{@link #updatePolicy}：生效时间未到不生效——
       EFFECTIVE_AT_PENDING）。</li>
 * </ul>
 */
public final class AccessPolicyService {
    /** 策略效果。 */
    public enum Effect { ALLOW, DENY, MFA_REQUIRED }

    /** 策略档（时间窗口/IP 段/频次/角色排除四条件＋效果＋生效时间）。 */
    public record Policy(String code, String resourcePrefix, String timeWindowStart,
            String timeWindowEnd, String ipPrefix, int rateLimit, String excludedRole,
            Effect effect, Instant effectiveAt, String author) {
    }

    /** 策略命中记录（分轨留痕——与审计日志不混写）。 */
    public record HitRecord(String id, String policyCode, String user, String ip,
            Effect effect, Instant at) {
    }

    /** 判定结果。 */
    public record Decision(Effect effect, String policyCode, String reason) {
    }

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, DUPLICATE, EFFECTIVE_AT_PENDING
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

    /** 存储端口（命中记录分轨仓）。 */
    public interface Repository {
        Optional<Policy> findPolicy(String code);

        void putPolicy(Policy policy);

        List<Policy> policies();

        void putHit(HitRecord hit);

        List<HitRecord> hits(String policyCode);

        int hitCount(String policyCode, String user);
    }

    private final Repository repository;
    private final Instant now;

    public AccessPolicyService(Repository repository) {
        this(repository, Instant.now());
    }

    public AccessPolicyService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }
    /**
     * 登记策略（按批准时效生效——effectiveAt 未到则标记待生效）。
     */
    public Policy define(String code, String resourcePrefix, String timeWindowStart,
            String timeWindowEnd, String ipPrefix, int rateLimit, String excludedRole,
            Effect effect, Instant effectiveAt, String author) throws RejectedException {
        if (repository.findPolicy(code).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        Policy policy = new Policy(code, resourcePrefix, timeWindowStart, timeWindowEnd,
                ipPrefix, rateLimit, excludedRole, effect,
                effectiveAt == null ? now : effectiveAt, author);
        repository.putPolicy(policy);
        return policy;
    }

    /**
     * 策略变更（反例：批准时效未到不生效——EFFECTIVE_AT_PENDING）。
     */
    public Policy updatePolicy(String code, Effect newEffect, Instant effectiveAt)
            throws RejectedException {
        Policy current = repository.findPolicy(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (effectiveAt != null && now.isBefore(effectiveAt)) {
            throw new RejectedException(RejectedException.Reason.EFFECTIVE_AT_PENDING);
        }
        Policy updated = new Policy(current.code(), current.resourcePrefix(),
                current.timeWindowStart(), current.timeWindowEnd(), current.ipPrefix(),
                current.rateLimit(), current.excludedRole(), newEffect,
                effectiveAt == null ? now : effectiveAt, current.author());
        repository.putPolicy(updated);
        return updated;
    }

    /**
     * 判定执行（时间窗口/IP 段/频次/角色排除四条件；任一命中拒绝规则→DENY；
       效果为 MFA_REQUIRED 且四条件全过→MFA_REQUIRED；否则 ALLOW。命中留痕分轨）。
     */
    public Decision evaluate(String policyCode, String user, String role, String ip) {
        Policy policy = repository.findPolicy(policyCode).orElse(null);
        if (policy == null) {
            return new Decision(Effect.ALLOW, null, "无适用策略");
        }
        Effect effect = Effect.ALLOW;
        String reason = "全部条件通过";
        // 时间窗口（HH:MM 字符串比较）
        String hhmm = now.toString().substring(11, 16);
        if (policy.timeWindowStart() != null && policy.timeWindowEnd() != null
                && (hhmm.compareTo(policy.timeWindowStart()) < 0
                    || hhmm.compareTo(policy.timeWindowEnd()) > 0)) {
            effect = Effect.DENY;
            reason = "时间窗口外";
        }
        // IP 段前缀
        if (effect == Effect.ALLOW && policy.ipPrefix() != null
                && (ip == null || !ip.startsWith(policy.ipPrefix()))) {
            effect = Effect.DENY;
            reason = "IP 段外";
        }
        // 频次限制
        if (effect == Effect.ALLOW && policy.rateLimit() > 0
                && repository.hitCount(policyCode, user) >= policy.rateLimit()) {
            effect = Effect.DENY;
            reason = "频次超限";
        }
        // 角色排除
        if (effect == Effect.ALLOW && policy.excludedRole() != null
                && policy.excludedRole().equals(role)) {
            effect = Effect.DENY;
            reason = "角色被排除";
        }
        // 四条件全过后按策略效果输出（DENY 策略=无条件拒；MFA=二次认证；ALLOW=放行）
        if (effect == Effect.ALLOW) {
            effect = policy.effect();
            reason = switch (policy.effect()) {
                case DENY -> "策略效果为拒绝";
                case MFA_REQUIRED -> "命中二次认证策略";
                case ALLOW -> "全部条件通过";
            };
        }
        // 命中留痕（分轨仓——与审计不混写）
        repository.putHit(new HitRecord("HIT-" + policyCode + "-" + now.toEpochMilli(),
                policyCode, user, ip, effect, now));
        return new Decision(effect, policyCode, reason);
    }

    /** 命中记录查询（可按权限查询——调用方鉴权后进入）。 */
    public List<HitRecord> hits(String policyCode) {
        return List.copyOf(repository.hits(policyCode));
    }

    /** 策略清单。 */
    public List<Policy> policies() {
        return List.copyOf(repository.policies());
    }
}
