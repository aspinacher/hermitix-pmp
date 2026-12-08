package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 访问策略域持久化实体（QA-42 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.policy=jpa，缺省 memory；Effect 存枚举名）。
 */
public class AccessPolicyEntities {

    @Entity
    public static class PolicyEntity {
        @Id
        String code;
        String resourcePrefix;
        String timeWindowStart;
        String timeWindowEnd;
        String ipPrefix;
        int rateLimit;
        String excludedRole;
        String effect;
        Instant effectiveAt;
        String author;
    }

    @Entity
    public static class HitRecordEntity {
        @Id
        String id;
        String policyCode;
        String user;
        String ip;
        String effect;
        Instant at;
    }
}
