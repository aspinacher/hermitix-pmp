package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 精准测试域持久化实体（QA-52 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.precision=jpa，缺省 memory；用例集 CSV）。
 */
public class PrecisionEntities {

    @Entity
    public static class RecommendationEntity {
        @Id
        String code;
        String changeRef;
        String caseCodesCsv;
        String status;
        String reason;
        String operator;
        Instant decidedAt;
        String failNote;
    }
}
