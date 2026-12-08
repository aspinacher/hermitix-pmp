package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 投递域持久化实体（QA-37 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.delivery=jpa，缺省 memory）。
 */
public class DeliveryEntities {

    @Entity
    public static class DeliveryEntity {
        @Id
        String id;
        String eventRef;
        String recipientId;
        String channel;
        String state;
        Instant at;
    }

    @Entity
    public static class SubscriptionEntity {
        @Id
        String eventType;
    }
}
