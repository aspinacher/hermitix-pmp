package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 安全测试域持久化实体（QA-50 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.sectest=jpa，缺省 memory；三聚合）。
 */
public class SecurityTestEntities {

    @Entity
    public static class SecCaseVersionEntity {
        @Id
        String caseKey;  // code|version 复合键
        String code;
        int version;
        String carrier;
        String script;
        String author;
        Instant at;
    }

    @Entity
    public static class SecRunEntity {
        @Id
        String id;
        String caseCode;
        int caseVersion;
        String carrier;
        String verdict;
        String finding;
        Instant at;
    }

    @Entity
    public static class SecEvidenceEntity {
        @Id
        String id;
        String runId;
        String fileName;
        String contentRef;
        Instant at;
    }
}
