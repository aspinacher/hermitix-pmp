package cn.hermitix.pmp.mgmt;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 通知领域（MGMT-05 切片；FR-M01 O6「干系人通知」＋原型 m01-09 通知中心）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>通知记录只增不删（append-only——无删改端口，历史留痕禁篡改）；</li>
 *   <li>通知对象必须为已启用通知的干系人（notifyEnabled=false 拒——
       RECIPIENT_DISABLED，「静音≠移除」的镜像口径）；</li>
 *   <li>通知锚定事件（{@link Notification.eventRef}——禁无事件空通知）；</li>
 *   <li>已读回执唯一可变位（同 QA 意见 resolved 口径——read 后内容不变）。</li>
 * </ul>
 */
public final class NotificationService {
    /** 通知记录（锚定事件＋接收人；只增不删）。 */
    public record Notification(String id, String eventRef, String charterCode,
            String recipientId, String channel, String content,
            Instant sentAt, boolean read) {
    }

    /** 干系人查询端口（复用 S6 Charter 域的干系人存储）。 */
    public interface StakeholderPort {
        Optional<CharterService.Stakeholder> findStakeholder(String id);
    }

    /** 通知存储端口（append-only）。 */
    public interface Repository {
        List<Notification> notifications();

        void put(Notification notification);
    }

    private final StakeholderPort stakeholders;
    private final Repository repository;
    private final Instant now;

    public NotificationService(StakeholderPort stakeholders, Repository repository) {
        this(stakeholders, repository, Instant.now());
    }

    public NotificationService(StakeholderPort stakeholders, Repository repository,
            Instant now) {
        this.stakeholders = stakeholders;
        this.repository = repository;
        this.now = now;
    }

    /**
     * 发送通知（反例：对象未启用通知拒——RECIPIENT_DISABLED；事件引用必填）。
     */
    public Notification send(String id, String eventRef, String charterCode,
            String recipientId, String content) throws RejectedException {
        if (eventRef == null || eventRef.isBlank()) {
            throw new RejectedException(RejectedException.Reason.NOT_FOUND);
        }
        CharterService.Stakeholder recipient = stakeholders.findStakeholder(recipientId)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (!recipient.notifyEnabled()) {
            // 「静音≠移除」的镜像：静音的干系人拒收新通知（但历史保留）
            throw new RejectedException(RejectedException.Reason.RECIPIENT_DISABLED);
        }
        Notification notification = new Notification(id, eventRef, charterCode,
                recipientId, recipient.channel(), content, now, false);
        repository.put(notification);
        return notification;
    }

    /** 已读回执（唯一可变位；read 后内容不变——同 QA 意见 resolved 口径）。 */
    public Notification markRead(String id) throws RejectedException {
        Optional<Notification> found = repository.notifications().stream()
                .filter(n -> n.id().equals(id)).findFirst();
        if (found.isEmpty()) {
            throw new RejectedException(RejectedException.Reason.NOT_FOUND);
        }
        Notification current = found.get();
        Notification next = new Notification(current.id(), current.eventRef(),
                current.charterCode(), current.recipientId(), current.channel(),
                current.content(), current.sentAt(), true);
        repository.put(next);
        return next;
    }

    /** 通知列表（按干系人筛选；只读直出）。 */
    public List<Notification> notificationsFor(String recipientId) {
        return repository.notifications().stream()
                .filter(n -> n.recipientId().equals(recipientId)).toList();
    }

    /** 全量通知列表。 */
    public List<Notification> notifications() {
        return List.copyOf(repository.notifications());
    }

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, RECIPIENT_DISABLED
        }

        private final Reason reason;

        public RejectedException(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }
}
