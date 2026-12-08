package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 前端测试域持久化实体（QA-49 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.uitest=jpa，缺省 memory；三聚合）。
 */
public class UiTestEntities {

    @Entity
    public static class UiCaseVersionEntity {
        @Id
        String caseKey;  // code|version 复合键
        String code;
        int version;
        String driver;
        String script;
        String author;
        Instant at;
    }

    @Entity
    public static class UiRunEntity {
        @Id
        String id;
        String caseCode;
        int caseVersion;
        String driver;
        String verdict;
        String assertionDetail;
        Instant at;
    }

    @Entity
    public static class VisualBaselineEntity {
        @Id
        String baselineKey;  // caseCode|breakpoint 复合键
        String caseCode;
        String breakpoint;
        String checksum;
        Instant approvedAt;
        String approver;
    }
}
