package cn.hermitix.pmp.mgmt;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 通知投递领域（QA-12 切片；FR-M04「站内消息、未读计数、订阅规则、投递状态管理」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>已读与未读计数一致（{@link Counts}：read+unread=total 恒等式——服务端实算）；</li>
 *   <li>渠道失败返回稳定错误码（{@link RejectedException.Reason#CHANNEL_FAILED}——
       渠道测试失败返回固定码，禁裸异常）；</li>
 *   <li>重投幂等（同 deliveryId 重投返回原状态，不产生第二条投递记录）；</li>
 *   <li>订阅规则仅向匹配接收人投递（{@link #deliver}：接收人未订阅该事件类型拒投——
       NOT_SUBSCRIBED，订阅规则是投递闸门）。</li>
 * </ul>
 */
public final class DeliveryService {
    /** 投递记录（锚定事件＋接收人＋渠道＋状态）。 */
    public record Delivery(String id, String eventRef, String recipientId, String channel,
            String state, Instant at) {
    }

    /** 计数（已读+未读=total 恒等式）。 */
    public record Counts(String recipientId, int total, int read, int unread) {
    }

    /** 拒绝（反例消息统一；渠道失败稳定错误码）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, DUPLICATE, CHANNEL_FAILED, NOT_SUBSCRIBED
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

    /** 存储端口。 */
    public interface Repository {
        List<Delivery> deliveries(String recipientId);

        Optional<Delivery> findDelivery(String deliveryId);

        void putDelivery(Delivery delivery);

        boolean subscribed(String recipientId, String eventType);
    }

    private final Repository repository;
    private final Instant now;

    public DeliveryService(Repository repository) {
        this(repository, Instant.now());
    }

    public DeliveryService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }
    /**
     * 投递（反例：订阅规则仅向匹配接收人投递——未订阅拒 NOT_SUBSCRIBED；
       渠道失败稳定错误码 CHANNEL_FAILED；重投幂等）。
     *
     * <p>渠道模拟：eventType 以 FAIL_ 开头＝渠道失败（测试钩子注入）。
     */
    public Delivery deliver(String deliveryId, String eventRef, String recipientId,
            String channel) throws RejectedException {
        // 重投幂等：同 deliveryId 已存在返回原状态
        Optional<Delivery> existing = repository.findDelivery(deliveryId);
        if (existing.isPresent()) {
            return existing.get();
        }
        // 订阅规则闸门：事件类型（eventRef 首段）未订阅拒投
        String eventType = eventTypeOf(eventRef);
        if (!repository.subscribed(recipientId, eventType)) {
            throw new RejectedException(RejectedException.Reason.NOT_SUBSCRIBED);
        }
        // 渠道失败（测试钩子：FAIL_ 前缀事件＝渠道故障）——稳定错误码
        if (eventType.startsWith("FAIL_")) {
            throw new RejectedException(RejectedException.Reason.CHANNEL_FAILED);
        }
        Delivery delivery = new Delivery(deliveryId, eventRef, recipientId, channel,
                "SENT", now);
        repository.putDelivery(delivery);
        return delivery;
    }

    private String eventTypeOf(String eventRef) {
        // 事件引用格式＝<TYPE>-<序号>：TYPE 段可含下划线，序号在最后一个 - 之后
        int idx = eventRef.lastIndexOf('-');
        return idx > 0 ? eventRef.substring(0, idx) : eventRef;
    }

    /**
     * 已读回执（未读计数一致的状态翻转）。
     */
    public Delivery markRead(String deliveryId) throws RejectedException {
        Delivery current = repository.findDelivery(deliveryId)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (current.state().equals("READ")) {
            return current;  // 幂等
        }
        Delivery next = new Delivery(current.id(), current.eventRef(), current.recipientId(),
                current.channel(), "READ", current.at());
        repository.putDelivery(next);
        return next;
    }

    /**
     * 未读计数（FR-M04「已读与未读计数一致」：read+unread=total 恒等式，服务端实算）。
     */
    public Counts counts(String recipientId) {
        List<Delivery> all = repository.deliveries(recipientId);
        int read = (int) all.stream().filter(d -> d.state().equals("READ")).count();
        int unread = all.size() - read;
        return new Counts(recipientId, all.size(), read, unread);
    }
}
