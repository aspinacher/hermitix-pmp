package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 通知域持久化实体（QA-40 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.notification=jpa，缺省 memory）。
 */
public class NotificationEntities {

    @Entity
    public static class NotificationEntity {
        @Id
        String id;
        String eventRef;
        String charterCode;
        String recipientId;
        String channel;
        String content;
        Instant sentAt;
        boolean read;
    }
}
