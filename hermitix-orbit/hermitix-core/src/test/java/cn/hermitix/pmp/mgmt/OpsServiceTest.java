package cn.hermitix.pmp.mgmt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.mgmt.OpsService.DiagRule;
import cn.hermitix.pmp.mgmt.OpsService.Incident;
import cn.hermitix.pmp.mgmt.OpsService.RejectedException;
import cn.hermitix.pmp.mgmt.OpsService.RejectedException.Reason;
import cn.hermitix.pmp.mgmt.OpsService.Repository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OpsServiceTest {
    private final InMemoryRepository repository = new InMemoryRepository();
    private final InMemoryAuditRepository auditRepo = new InMemoryAuditRepository();
    private OpsService service;

    private static final class InMemoryRepository implements Repository {
        private final List<DiagRule> rules = new ArrayList<>();
        private final Map<String, List<String>> pools = new LinkedHashMap<>();
        private final List<Incident> incidents = new ArrayList<>();

        @Override
        public List<DiagRule> rules() {
            return List.copyOf(rules);
        }

        @Override
        public void putRule(DiagRule rule) {
            rules.add(rule);
        }

        @Override
        public List<String> pool(String poolName) {
            return pools.getOrDefault(poolName, List.of());
        }

        @Override
        public void putPool(String poolName, List<String> resourceCodes) {
            pools.put(poolName, resourceCodes);
        }

        @Override
        public List<Incident> incidents() {
            return List.copyOf(incidents);
        }

        @Override
        public void putIncident(Incident incident) {
            incidents.removeIf(i -> i.code().equals(incident.code()));
            incidents.add(incident);
        }
    }

    private static final class InMemoryAuditRepository implements AuditService.Repository {
        private final List<AuditService.AuditEntry> data = new ArrayList<>();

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

    @BeforeEach
    void setUp() {
        service = new OpsService(repository, new AuditService(auditRepo),
                Instant.parse("2026-12-07T10:00:00Z"));
    }

    @Test
    @DisplayName("反例：同优先级同条件诊断规则冲突拒绝（RULE_CONFLICT——禁静默覆盖）")
    void ruleConflictRejected() throws Exception {
        service.addRule("R-1", "cpu>90%", 1, "重启服务", "zhangqm");
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.addRule("R-2", "cpu>90%", 1, "扩容", "lisi"));
        assertEquals(Reason.RULE_CONFLICT, failure.reason());
        assertEquals(1, service.rules().size());  // 未被覆盖
    }

    @Test
    @DisplayName("正例：资源池字典（去重）＋编排动作留痕（经审计域五元组）")
    void actionWithAuditTrail() throws Exception {
        service.definePool("app-servers", List.of("SRV-1", "SRV-1", "SRV-2"));
        assertEquals(2, repository.pool("app-servers").size());  // 字典去重
        service.runAction("app-servers", "SRV-1", "重启", "zhangqm");
        assertEquals(1, auditRepo.data.size());  // 操作留痕
        assertEquals("重启", auditRepo.data.get(0).afterValue());
        // 池外资源拒
        RejectedException outside = assertThrows(RejectedException.class,
                () -> service.runAction("app-servers", "SRV-99", "重启", "zhangqm"));
        assertEquals(Reason.NOT_FOUND, outside.reason());
    }

    @Test
    @DisplayName("正反闭环：事件创建→分派→升级（等级只升不降——P3→P1 合法 P1→P3 拒）")
    void incidentLifecycle() throws Exception {
        service.openIncident("INC-1", "CPU 打满", "P3");
        Incident dispatched = service.dispatch("INC-1", "lisi");
        assertEquals("DISPATCHED", dispatched.state());
        // 升级：P3→P1 合法
        Incident escalated = service.escalate("INC-1", "P1");
        assertEquals("P1", escalated.level());
        assertEquals("DISPATCHED", escalated.state());  // 状态不变
        // 降级拒
        RejectedException downgrade = assertThrows(RejectedException.class,
                () -> service.escalate("INC-1", "P3"));
        assertEquals(Reason.LEVEL_DOWNGRADE, downgrade.reason());
        // 二次分派拒（非法跃迁）
        RejectedException redispatch = assertThrows(RejectedException.class,
                () -> service.dispatch("INC-1", "wangwu"));
        assertEquals(Reason.ILLEGAL_TRANSITION, redispatch.reason());
    }
}
