package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 造数域持久化实体（QA-46 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.datafactory=jpa，缺省 memory；四聚合）。
 */
public class DataFactoryEntities {

    @Entity
    public static class DslScriptEntity {
        @Id
        String code;
        String name;
        String dsl;
        String author;
        Instant at;
    }

    @Entity
    public static class PoolEntryEntity {
        @Id
        String entryId;  // poolCode+key 复合键序列化
        String poolCode;
        String key;
        String value;
    }

    @Entity
    public static class ClaimEntity {
        @Id
        String id;
        String poolCode;
        String key;
        String claimant;
        Instant claimedAt;
        boolean released;
    }

    @Entity
    public static class DataRowEntity {
        @Id
        String id;
        String scriptCode;
        String claimId;
        String payload;
        Instant at;
    }
}
