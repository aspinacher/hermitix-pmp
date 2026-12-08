package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 运维域持久化实体（QA-39 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.ops=jpa，缺省 memory；池资源 CSV 序列化）。
 */
public class OpsEntities {

    @Entity
    public static class DiagRuleEntity {
        @Id
        String code;
        String condition;
        int priority;
        String action;
        String author;
        Instant at;
    }

    @Entity
    public static class ResourcePoolEntity {
        @Id
        String poolName;
        String resourceCodesCsv;
    }

    @Entity
    public static class IncidentEntity {
        @Id
        String code;
        String summary;
        String level;
        String state;
        String assignee;
        Instant at;
    }
}
