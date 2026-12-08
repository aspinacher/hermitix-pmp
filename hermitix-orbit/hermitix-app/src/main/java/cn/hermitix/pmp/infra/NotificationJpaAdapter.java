package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.mgmt.NotificationService;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface NotificationJpaRepository extends JpaRepository<NotificationEntities.NotificationEntity, String> {
}

/**
 * QA-40：通知域 JPA 适配器（Q1 模式扩展）。
 * 启用开关：hermitix.persistence.notification=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.notification", havingValue = "jpa")
public class NotificationJpaAdapter implements NotificationService.Repository {

    private final NotificationJpaRepository notifications;

    public NotificationJpaAdapter(NotificationJpaRepository notifications) {
        this.notifications = notifications;
    }

    @Override
    public List<NotificationService.Notification> notifications() {
        return notifications.findAll().stream()
                .map(e -> new NotificationService.Notification(e.id, e.eventRef,
                        e.charterCode, e.recipientId, e.channel, e.content,
                        e.sentAt, e.read))
                .toList();
    }

    @Override
    public void put(NotificationService.Notification notification) {
        NotificationEntities.NotificationEntity e = new NotificationEntities.NotificationEntity();
        e.id = notification.id();
        e.eventRef = notification.eventRef();
        e.charterCode = notification.charterCode();
        e.recipientId = notification.recipientId();
        e.channel = notification.channel();
        e.content = notification.content();
        e.sentAt = notification.sentAt();
        e.read = notification.read();
        notifications.save(e);
    }
}
