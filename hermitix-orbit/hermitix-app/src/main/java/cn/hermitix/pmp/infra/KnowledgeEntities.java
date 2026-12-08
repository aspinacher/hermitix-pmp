package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 知识域持久化实体（QA-36 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.knowledge=jpa，缺省 memory）。
 */
public class KnowledgeEntities {

    @Entity
    public static class DocNodeEntity {
        @Id
        String code;
        String title;
        String parentCode;
        String author;
        Instant at;
    }

    @Entity
    public static class KnowledgeItemEntity {
        @Id
        String code;
        String title;
        String content;
        String sourceRef;
        String author;
        Instant at;
    }

    @Entity
    public static class ReportItemEntity {
        @Id
        String reportId;
        String title;
        String summary;
        Instant at;
    }

    @Entity
    public static class ShareRefEntity {
        @Id
        String shareId;
        String targetCode;
        String holder;
        Instant expiresAt;
        boolean revoked;
    }
}
