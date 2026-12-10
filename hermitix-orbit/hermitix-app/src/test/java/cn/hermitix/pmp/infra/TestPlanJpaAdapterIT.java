package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;

import cn.hermitix.pmp.testing.TestPlanService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-45：测试计划域 jpa 模式 H2 往返（计划/执行记录/CSV 反序列化 round-trip）。
 */
@SpringBootTest(properties = "hermitix.persistence.testplan=jpa")
class TestPlanJpaAdapterIT {

    @Autowired
    private TestPlanJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：测试计划域 H2 往返（计划/执行 round-trip）")
    void testPlanRoundTrip() throws Exception {
        var service = new TestPlanService(adapter,
                Instant.parse("2026-12-07T10:00:00Z"));
        // 计划创建→流转 ACTIVE→挂接（attachCase 需激活态）
        service.create("TP-J", "JPA 计划", "zhangqm", "PRJ-AP");
        service.transition("TP-J", TestPlanService.PlanStatus.ACTIVE);
        service.attachCase("TP-J", "CASE-J1");
        service.attachCase("TP-J", "CASE-J2");
        assertEquals("JPA 计划", adapter.findPlan("TP-J").orElseThrow().name());
        assertEquals(2, adapter.findPlan("TP-J").orElseThrow().caseCodes().size());
        // 执行
        service.recordExecution("EX-J", "TP-J", "CASE-J1",
                cn.hermitix.pmp.testing.CaseService.ExecutionVerdict.PASSED, "zhangqm");
        assertEquals(1, adapter.executions("TP-J").size());
        // CSV 反序列化回读（Set 无序——size 断言）
        assertEquals(2, adapter.plans().stream()
                .filter(p -> p.code().equals("TP-J")).findFirst().orElseThrow()
                .caseCodes().size());
    }
}
