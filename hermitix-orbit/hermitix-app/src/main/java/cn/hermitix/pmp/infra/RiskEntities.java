package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 风险域持久化实体（QA-35 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.risk=jpa，缺省 memory）。
 */
public class RiskEntities {

    @Entity
    public static class RiskEntity {
        @Id
        String code;
        String title;
        String level;
        String state;
        String projectCode;
        String incidentCode;
        String owner;
        Instant at;
    }

    @Entity
    public static class BaselineArchivedEntity {
        @Id
        String baselineCode;
    }
}
