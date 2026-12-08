package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 性能域持久化实体（QA-48 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.performance=jpa，缺省 memory；五聚合）。
 */
public class PerformanceEntities {

    @Entity
    public static class PerfScriptEntity {
        @Id
        String code;
        String name;
        String dsl;
        String status;
        String validationError;
        String author;
        Instant at;
    }

    @Entity
    public static class ScenarioEntity {
        @Id
        String code;
        String name;
        String scriptCode;
        int threadCount;
        int durationSeconds;
    }

    @Entity
    public static class ScenarioRunEntity {
        @Id
        String id;
        String scenarioCode;
        Instant startedAt;
        Instant finishedAt;
        String trigger;
    }

    @Entity
    public static class MonitorSampleEntity {
        @Id
        String id;
        String runId;
        long tps;
        long avgResponseMs;
        long errorCount;
        Instant at;
    }

    @Entity
    public static class PerfReportEntity {
        @Id
        String code;
        String runId;
        String summary;
        Instant generatedAt;
        String operator;
    }
}
