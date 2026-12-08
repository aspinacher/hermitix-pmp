package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 混沌域持久化实体（QA-51 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.chaos=jpa，缺省 memory；目标节点 CSV）。
 */
public class ChaosEntities {

    @Entity
    public static class ScenarioEntity {
        @Id
        String code;
        String name;
        String faultTemplate;
        String steadyStateMetric;
        String hypothesis;
        String targetNodesCsv;
        String abortCondition;
        String author;
        Instant at;
    }

    @Entity
    public static class RunRecordEntity {
        @Id
        String id;
        String scenarioCode;
        String state;
        String injectionResult;
        String rollbackNote;
        Instant at;
    }
}
