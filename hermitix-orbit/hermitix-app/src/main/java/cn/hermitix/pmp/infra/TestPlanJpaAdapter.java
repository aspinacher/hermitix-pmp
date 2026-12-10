package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.testing.CaseService;
import cn.hermitix.pmp.testing.TestPlanService;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface TestPlanJpaRepository extends JpaRepository<TestPlanEntities.TestPlanEntity, String> {
}

interface PlanExecutionJpaRepository extends JpaRepository<TestPlanEntities.PlanExecutionEntity, String> {

    List<TestPlanEntities.PlanExecutionEntity> findByPlanCode(String planCode);
}

/**
 * QA-45：测试计划域 JPA 适配器（Q1 模式扩展）。
 * 启用开关：hermitix.persistence.testplan=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.testplan", havingValue = "jpa")
public class TestPlanJpaAdapter implements TestPlanService.Repository {

    private final TestPlanJpaRepository plans;
    private final PlanExecutionJpaRepository executions;

    public TestPlanJpaAdapter(TestPlanJpaRepository plans,
            PlanExecutionJpaRepository executions) {
        this.plans = plans;
        this.executions = executions;
    }

    private static java.util.Set<String> csvToSet(String csv) {
        // 空串守卫（空集 join 出 "" 会反序列化成含空串元素——真实缺陷 IT 首轮拦截）
        if (csv == null || csv.isEmpty()) {
            return java.util.Set.of();
        }
        return java.util.Set.of(csv.split(","));
    }

    @Override
    public List<TestPlanService.TestPlan> plans() {
        return plans.findAll().stream()
                .map(e -> new TestPlanService.TestPlan(e.code, e.name, e.owner, e.projectCode,
                        TestPlanService.PlanStatus.valueOf(e.status),
                        csvToSet(e.caseCodesCsv), e.activatedAt))
                .toList();
    }

    @Override
    public Optional<TestPlanService.TestPlan> findPlan(String code) {
        return plans.findById(code).map(e -> new TestPlanService.TestPlan(
                e.code, e.name, e.owner, e.projectCode, TestPlanService.PlanStatus.valueOf(e.status),
                csvToSet(e.caseCodesCsv), e.activatedAt));
    }

    @Override
    public void putPlan(TestPlanService.TestPlan plan) {
        TestPlanEntities.TestPlanEntity e = new TestPlanEntities.TestPlanEntity();
        e.code = plan.code();
        e.name = plan.name();
        e.owner = plan.owner();
        e.projectCode = plan.projectCode();
        e.status = plan.status().name();
        e.caseCodesCsv = String.join(",", plan.caseCodes());
        e.activatedAt = plan.activatedAt();
        plans.save(e);
    }

    @Override
    public List<TestPlanService.PlanExecution> executions(String planCode) {
        return executions.findByPlanCode(planCode).stream()
                .map(e -> new TestPlanService.PlanExecution(e.id, e.planCode, e.caseCode,
                        CaseService.ExecutionVerdict.valueOf(e.verdict), e.executor, e.at))
                .toList();
    }

    @Override
    public void putExecution(TestPlanService.PlanExecution record) {
        TestPlanEntities.PlanExecutionEntity e = new TestPlanEntities.PlanExecutionEntity();
        e.id = record.id();
        e.planCode = record.planCode();
        e.caseCode = record.caseCode();
        e.verdict = record.verdict().name();
        e.executor = record.executor();
        e.at = record.at();
        executions.save(e);
    }
}
