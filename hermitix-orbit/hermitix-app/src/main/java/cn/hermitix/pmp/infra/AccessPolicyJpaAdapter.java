package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.access.AccessPolicyService;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface PolicyJpaRepository extends JpaRepository<AccessPolicyEntities.PolicyEntity, String> {
}

interface HitRecordJpaRepository extends JpaRepository<AccessPolicyEntities.HitRecordEntity, String> {

    List<AccessPolicyEntities.HitRecordEntity> findByPolicyCode(String policyCode);

    List<AccessPolicyEntities.HitRecordEntity> findByPolicyCodeAndUser(String policyCode,
            String user);
}

/**
 * QA-42：访问策略域 JPA 适配器（Q1 模式扩展）。
 * 启用开关：hermitix.persistence.policy=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.policy", havingValue = "jpa")
public class AccessPolicyJpaAdapter implements AccessPolicyService.Repository {

    private final PolicyJpaRepository policies;
    private final HitRecordJpaRepository hits;

    public AccessPolicyJpaAdapter(PolicyJpaRepository policies,
            HitRecordJpaRepository hits) {
        this.policies = policies;
        this.hits = hits;
    }

    @Override
    public Optional<AccessPolicyService.Policy> findPolicy(String code) {
        return policies.findById(code).map(e -> new AccessPolicyService.Policy(
                e.code, e.resourcePrefix, e.timeWindowStart, e.timeWindowEnd,
                e.ipPrefix, e.rateLimit, e.excludedRole,
                AccessPolicyService.Effect.valueOf(e.effect), e.effectiveAt, e.author));
    }

    @Override
    public void putPolicy(AccessPolicyService.Policy policy) {
        AccessPolicyEntities.PolicyEntity e = new AccessPolicyEntities.PolicyEntity();
        e.code = policy.code();
        e.resourcePrefix = policy.resourcePrefix();
        e.timeWindowStart = policy.timeWindowStart();
        e.timeWindowEnd = policy.timeWindowEnd();
        e.ipPrefix = policy.ipPrefix();
        e.rateLimit = policy.rateLimit();
        e.excludedRole = policy.excludedRole();
        e.effect = policy.effect().name();
        e.effectiveAt = policy.effectiveAt();
        e.author = policy.author();
        policies.save(e);
    }

    @Override
    public List<AccessPolicyService.Policy> policies() {
        return policies.findAll().stream()
                .map(e -> new AccessPolicyService.Policy(e.code, e.resourcePrefix,
                        e.timeWindowStart, e.timeWindowEnd, e.ipPrefix, e.rateLimit,
                        e.excludedRole, AccessPolicyService.Effect.valueOf(e.effect),
                        e.effectiveAt, e.author))
                .toList();
    }

    @Override
    public void putHit(AccessPolicyService.HitRecord hit) {
        AccessPolicyEntities.HitRecordEntity e = new AccessPolicyEntities.HitRecordEntity();
        e.id = hit.id();
        e.policyCode = hit.policyCode();
        e.user = hit.user();
        e.ip = hit.ip();
        e.effect = hit.effect().name();
        e.at = hit.at();
        hits.save(e);
    }

    @Override
    public List<AccessPolicyService.HitRecord> hits(String policyCode) {
        return hits.findByPolicyCode(policyCode).stream()
                .map(e -> new AccessPolicyService.HitRecord(e.id, e.policyCode, e.user,
                        e.ip, AccessPolicyService.Effect.valueOf(e.effect), e.at))
                .toList();
    }

    @Override
    public int hitCount(String policyCode, String user) {
        return hits.findByPolicyCodeAndUser(policyCode, user).size();
    }
}
