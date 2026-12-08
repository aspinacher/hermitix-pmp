package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.mgmt.DeliveryService;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface DeliveryJpaRepository extends JpaRepository<DeliveryEntities.DeliveryEntity, String> {

    List<DeliveryEntities.DeliveryEntity> findByRecipientId(String recipientId);
}

interface SubscriptionJpaRepository extends JpaRepository<DeliveryEntities.SubscriptionEntity, String> {
}

/**
 * QA-37：投递域 JPA 适配器（Q1 模式扩展）。
 * 启用开关：hermitix.persistence.delivery=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.delivery", havingValue = "jpa")
public class DeliveryJpaAdapter implements DeliveryService.Repository {

    private final DeliveryJpaRepository deliveries;
    private final SubscriptionJpaRepository subscriptions;

    public DeliveryJpaAdapter(DeliveryJpaRepository deliveries,
            SubscriptionJpaRepository subscriptions) {
        this.deliveries = deliveries;
        this.subscriptions = subscriptions;
    }

    @Override
    public List<DeliveryService.Delivery> deliveries(String recipientId) {
        return deliveries.findByRecipientId(recipientId).stream()
                .map(e -> new DeliveryService.Delivery(e.id, e.eventRef, e.recipientId,
                        e.channel, e.state, e.at))
                .toList();
    }

    @Override
    public Optional<DeliveryService.Delivery> findDelivery(String deliveryId) {
        return deliveries.findById(deliveryId).map(e -> new DeliveryService.Delivery(
                e.id, e.eventRef, e.recipientId, e.channel, e.state, e.at));
    }

    @Override
    public void putDelivery(DeliveryService.Delivery delivery) {
        DeliveryEntities.DeliveryEntity e = new DeliveryEntities.DeliveryEntity();
        e.id = delivery.id();
        e.eventRef = delivery.eventRef();
        e.recipientId = delivery.recipientId();
        e.channel = delivery.channel();
        e.state = delivery.state();
        e.at = delivery.at();
        deliveries.save(e);
    }

    @Override
    public boolean subscribed(String recipientId, String eventType) {
        // 订阅表数据行判定（缺省订阅全事件——种子空表视为全订阅，与 memory 口径一致）
        return subscriptions.count() == 0 || subscriptions.existsById(eventType);
    }
}
