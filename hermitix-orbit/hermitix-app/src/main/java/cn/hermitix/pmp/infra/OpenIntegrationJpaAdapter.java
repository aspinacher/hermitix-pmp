package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.access.OpenIntegrationService;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface ApiKeyJpaRepository extends JpaRepository<OpenIntegrationEntities.ApiKeyEntity, String> {
}

interface WebhookDeliveryJpaRepository extends JpaRepository<OpenIntegrationEntities.WebhookDeliveryEntity, String> {
}

/**
 * QA-34：开放集成域 JPA 适配器（Q1 模式扩展）。
 * 启用开关：hermitix.persistence.open=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.open", havingValue = "jpa")
public class OpenIntegrationJpaAdapter implements OpenIntegrationService.Repository {

    private final ApiKeyJpaRepository keys;
    private final WebhookDeliveryJpaRepository deliveries;

    public OpenIntegrationJpaAdapter(ApiKeyJpaRepository keys,
            WebhookDeliveryJpaRepository deliveries) {
        this.keys = keys;
        this.deliveries = deliveries;
    }

    @Override
    public Optional<OpenIntegrationService.ApiKey> findKey(String keyId) {
        return keys.findById(keyId).map(e -> new OpenIntegrationService.ApiKey(
                e.keyId, e.holder, e.secretHash, e.revoked, e.issuedAt));
    }

    @Override
    public void putKey(OpenIntegrationService.ApiKey key) {
        OpenIntegrationEntities.ApiKeyEntity e = new OpenIntegrationEntities.ApiKeyEntity();
        e.keyId = key.keyId();
        e.holder = key.holder();
        e.secretHash = key.secretHash();
        e.revoked = key.revoked();
        e.issuedAt = key.issuedAt();
        keys.save(e);
    }

    @Override
    public Optional<OpenIntegrationService.WebhookDelivery> findDelivery(String deliveryId) {
        return deliveries.findById(deliveryId).map(e -> new OpenIntegrationService.WebhookDelivery(
                e.deliveryId, e.eventRef, e.endpoint, e.state, e.at));
    }

    @Override
    public void putDelivery(OpenIntegrationService.WebhookDelivery delivery) {
        OpenIntegrationEntities.WebhookDeliveryEntity e = new OpenIntegrationEntities.WebhookDeliveryEntity();
        e.deliveryId = delivery.deliveryId();
        e.eventRef = delivery.eventRef();
        e.endpoint = delivery.endpoint();
        e.state = delivery.state();
        e.at = delivery.at();
        deliveries.save(e);
    }
}
