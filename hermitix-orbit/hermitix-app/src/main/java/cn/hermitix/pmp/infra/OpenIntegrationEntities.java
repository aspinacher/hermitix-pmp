package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 开放集成域持久化实体（QA-34 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.open=jpa，缺省 memory）。
 */
public class OpenIntegrationEntities {

    @Entity
    public static class ApiKeyEntity {
        @Id
        String keyId;
        String holder;
        String secretHash;
        boolean revoked;
        Instant issuedAt;
    }

    @Entity
    public static class WebhookDeliveryEntity {
        @Id
        String deliveryId;
        String eventRef;
        String endpoint;
        String state;
        Instant at;
    }
}
