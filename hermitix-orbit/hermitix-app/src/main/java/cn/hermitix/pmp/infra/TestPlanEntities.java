package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 测试计划域持久化实体（QA-45 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.testplan=jpa，缺省 memory；用例集 CSV/verdict 存枚举名）。
 */
public class TestPlanEntities {

    @Entity
    public static class TestPlanEntity {
        @Id
        String code;
        String name;
        String owner;
        String projectCode;
        String status;
        String caseCodesCsv;
        Instant activatedAt;
    }

    @Entity
    public static class PlanExecutionEntity {
        @Id
        String id;
        String planCode;
        String caseCode;
        String verdict;
        String executor;
        Instant at;
    }
}
