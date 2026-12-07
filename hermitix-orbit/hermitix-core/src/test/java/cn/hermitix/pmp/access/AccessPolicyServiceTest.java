package cn.hermitix.pmp.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.access.AccessPolicyService.Decision;
import cn.hermitix.pmp.access.AccessPolicyService.Effect;
import cn.hermitix.pmp.access.AccessPolicyService.HitRecord;
import cn.hermitix.pmp.access.AccessPolicyService.Policy;
import cn.hermitix.pmp.access.AccessPolicyService.RejectedException;
import cn.hermitix.pmp.access.AccessPolicyService.RejectedException.Reason;
import cn.hermitix.pmp.access.AccessPolicyService.Repository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AccessPolicyServiceTest {
    private final InMemoryRepository repository = new InMemoryRepository();
    private AccessPolicyService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, Policy> policies = new LinkedHashMap<>();
        private final List<HitRecord> hits = new ArrayList<>();

        @Override
        public Optional<Policy> findPolicy(String code) {
            return Optional.ofNullable(policies.get(code));
        }

        @Override
        public void putPolicy(Policy policy) {
            policies.put(policy.code(), policy);
        }

        @Override
        public List<Policy> policies() {
            return List.copyOf(policies.values());
        }

        @Override
        public void putHit(HitRecord hit) {
            hits.add(hit);
        }

        @Override
        public List<HitRecord> hits(String policyCode) {
            return hits.stream().filter(h -> h.policyCode().equals(policyCode)).toList();
        }

        @Override
        public int hitCount(String policyCode, String user) {
            return (int) hits.stream()
                    .filter(h -> h.policyCode().equals(policyCode) && h.user().equals(user))
                    .count();
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        service = new AccessPolicyService(repository, Instant.parse("2026-12-07T10:00:00Z"));
        service.define("POL-1", "/api/v1/mgmt", "08:00", "18:00", "10.0.", 3, null,
                Effect.ALLOW, null, "zhangqm");
    }

    @Test
    @DisplayName("正例：四条件全过→ALLOW；命中留痕（分轨仓）")
    void allowWithHitRecord() {
        Decision decision = service.evaluate("POL-1", "zhangqm", "dev", "10.0.0.1");
        assertEquals(Effect.ALLOW, decision.effect());
        assertEquals(1, service.hits("POL-1").size());  // 命中留痕
    }

    @Test
    @DisplayName("反例：IP 段外拒（DENY）＋频次超限拒（第 4 次）")
    void denyConditions() {
        Decision wrongIp = service.evaluate("POL-1", "zhangqm", "dev", "192.168.1.1");
        assertEquals(Effect.DENY, wrongIp.effect());
        assertEquals("IP 段外", wrongIp.reason());
        // 频次：3 次后第 4 次拒
        service.evaluate("POL-1", "lisi", "dev", "10.0.0.1");
        service.evaluate("POL-1", "lisi", "dev", "10.0.0.1");
        service.evaluate("POL-1", "lisi", "dev", "10.0.0.1");
        Decision rateLimited = service.evaluate("POL-1", "lisi", "dev", "10.0.0.1");
        assertEquals(Effect.DENY, rateLimited.effect());
        assertEquals("频次超限", rateLimited.reason());
    }

    @Test
    @DisplayName("正例：二次认证策略（全过但效果 MFA_REQUIRED）")
    void mfaRequired() throws Exception {
        service.define("POL-MFA", "/api/v1/admin", null, null, null, 0, null,
                Effect.MFA_REQUIRED, null, "zhangqm");
        Decision decision = service.evaluate("POL-MFA", "zhangqm", "dev", "10.0.0.1");
        assertEquals(Effect.MFA_REQUIRED, decision.effect());
    }

    @Test
    @DisplayName("反例：策略变更批准时效未到不生效（EFFECTIVE_AT_PENDING）")
    void updatePendingRejected() {
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.updatePolicy("POL-1", Effect.DENY,
                        Instant.parse("2026-12-08T10:00:00Z")));  // 明天才生效
        assertEquals(Reason.EFFECTIVE_AT_PENDING, failure.reason());
    }

    @Test
    @DisplayName("正例：策略变更即时生效（effectiveAt=null）；角色排除拒")
    void updateImmediateAndRoleExcluded() throws Exception {
        service.updatePolicy("POL-1", Effect.DENY, null);
        Decision denied = service.evaluate("POL-1", "zhangqm", "dev", "10.0.0.1");
        assertEquals(Effect.DENY, denied.effect());
        // 角色排除（新策略）
        service.define("POL-ROLE", "/api/v1/x", null, null, null, 0, "intern",
                Effect.ALLOW, null, "zhangqm");
        Decision roleDenied = service.evaluate("POL-ROLE", "lisi", "intern", "10.0.0.1");
        assertEquals(Effect.DENY, roleDenied.effect());
        assertEquals("角色被排除", roleDenied.reason());
    }
}
