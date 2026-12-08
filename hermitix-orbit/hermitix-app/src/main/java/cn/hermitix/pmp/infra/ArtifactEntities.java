package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import java.time.Instant;

/**
 * 制品域持久化实体（QA-44 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.artifact=jpa，缺省 memory；内容 @Lob 二进制）。
 */
public class ArtifactEntities {

    @Entity
    public static class ArtifactEntity {
        @Id
        String code;
        String name;
        String type;
        long sizeBytes;
        String checksum;
        String uploader;
        Instant uploadedAt;
    }

    @Entity
    public static class ArtifactContentEntity {
        @Id
        String code;
        @Lob
        byte[] content;
    }

    @Entity
    public static class DownloadTokenEntity {
        @Id
        String token;
        String artifactCode;
        String holder;
        Instant expiresAt;
        boolean used;
    }
}
