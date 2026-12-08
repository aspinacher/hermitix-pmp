package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;

import cn.hermitix.pmp.access.AccessPolicyService;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-42：访问策略域 jpa 模式 H2 往返（策略/命中留痕/计数 round-trip）。
 */
@SpringBootTest(properties = "hermitix.persistence.policy=jpa")
class AccessPolicyJpaAdapterIT {

    @Autowired
    private AccessPolicyJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：访问策略域 H2 往返（策略/命中留痕/计数 round-trip）")
    void policyRoundTrip() throws Exception {
        var service = new AccessPolicyService(adapter,
                Instant.parse("2026-12-07T10:00:00Z"));
        // 策略创建（Effect 枚举序列化回读）
        AccessPolicyService.Policy policy = service.define("POL-J", "/api/v1/**",
                null, null, null, 100, null, AccessPolicyService.Effect.MFA_REQUIRED,
                Instant.EPOCH, "zhangqm");
        assertEquals(AccessPolicyService.Effect.MFA_REQUIRED,
                adapter.findPolicy("POL-J").orElseThrow().effect());
        // 命中留痕（分轨口径）＋计数
        service.evaluate("POL-J", "zhangqm", null, "10.0.0.1");
        assertEquals(1, adapter.hits("POL-J").size());
        assertEquals(1, adapter.hitCount("POL-J", "zhangqm"));
    }
}
