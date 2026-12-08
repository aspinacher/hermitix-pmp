package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 追溯域持久化实体（QA-55 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.trace=jpa，缺省 memory；评论独立表）。
 */
public class TraceEntities {

    @Entity
    public static class ReviewCommentEntity {
        @Id
        String id;
        String targetCode;
        String targetKind;
        String author;
        String content;
        Instant at;
        boolean resolved;
    }
}
