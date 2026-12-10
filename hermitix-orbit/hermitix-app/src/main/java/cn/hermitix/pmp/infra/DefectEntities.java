package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 缺陷域持久化实体（QA-54 切片：Q1 模式扩展收官——
 * 启用开关 hermitix.persistence.defect=jpa，缺省 memory；关联用例 CSV）。
 */
public class DefectEntities {

    @Entity
    public static class DefectEntity {
        @Id
        String code;
        String title;
        String severity;
        String projectCode;
        String status;
        String sourceCase;
        String linkedCasesCsv;
        String verifyNote;
        String reporter;
        Instant at;
    }

    @Entity
    public static class EvidenceEntity {
        @Id
        String id;
        String defectCode;
        String fileName;
        String contentRef;
        Instant at;
    }
}
