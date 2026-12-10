package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 自动化域持久化实体（QA-53 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.automation=jpa，缺省 memory；三聚合）。
 */
public class AutomationEntities {

    @Entity
    public static class SpecVersionEntity {
        @Id
        String specKey;  // code|version 复合键
        String code;
        int version;
        String projectCode;
        String framework;
        String script;
        String author;
        Instant at;
    }

    @Entity
    public static class AutoRunEntity {
        @Id
        String id;
        String specCode;
        int specVersion;
        String trigger;
        String verdict;
        String retryPolicy;
        int attempt;
        String flakyNote;
        Instant at;
    }

    @Entity
    public static class FlakyMarkEntity {
        @Id
        String specCode;
        String note;
    }
}
