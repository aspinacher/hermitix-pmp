package cn.hermitix.pmp.access;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 开放集成领域（QA-26 切片；FR-M05 P2「经批准的 API Key、Webhook」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>经批准签发（{@link #issueKey}：未批准申请拒——KEY_NOT_APPROVED；签发留痕）；</li>
 *   <li>签名失败拒绝（{@link #verify}：签名不符拒——SIGNATURE_INVALID；已撤销拒）;</li>
 *   <li>重放幂等（{@link #deliverWebhook}：同 deliveryId 返回原状态不重复投递）；</li>
 *   <li>外部不可达有降级记录且不丢失内部业务事实（{@link #deliverWebhook}：投递失败→
       DEGRADED 状态落库（内部事实保留），非抛异常丢弃——降级记录可重投）。</li>
 * </ul>
 */
public final class OpenIntegrationService {
    /** API Key（经批准签发；可撤销）。 */
    public record ApiKey(String keyId, String holder, String secretHash, boolean revoked,
            Instant issuedAt) {
    }

    /** Webhook 投递记录（SENT/DEGRADED；重放幂等）。 */
    public record WebhookDelivery(String deliveryId, String eventRef, String endpoint,
            String state, Instant at) {
    }

    /** 拒绝（反例消息统一；detail 三件套一次写齐）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, DUPLICATE, KEY_NOT_APPROVED, SIGNATURE_INVALID, KEY_REVOKED
        }

        private final Reason reason;
        private final String detail;

        public RejectedException(Reason reason) {
            super(reason.name());
            this.reason = reason;
            this.detail = null;
        }

        public RejectedException(Reason reason, String detail) {
            super(detail == null ? reason.name() : detail);
            this.reason = reason;
            this.detail = detail;
        }

        public Reason reason() {
            return reason;
        }

        public String detail() {
            return detail;
        }
    }

    /** 存储端口。 */
    public interface Repository {
        Optional<ApiKey> findKey(String keyId);

        void putKey(ApiKey key);

        Optional<WebhookDelivery> findDelivery(String deliveryId);

        void putDelivery(WebhookDelivery delivery);
    }

    private final Repository repository;
    private final Instant now;

    public OpenIntegrationService(Repository repository) {
        this(repository, null, Instant.now());
    }

    public OpenIntegrationService(Repository repository, Instant now) {
        this(repository, null, now);
    }

    private final DefectSinkPort defectSink;

    public OpenIntegrationService(Repository repository, DefectSinkPort defectSink, Instant now) {
        this.repository = repository;
        this.defectSink = defectSink;
        this.now = now;
    }
    /**
     * 签发 API Key（反例：未批准申请拒——KEY_NOT_APPROVED；密钥只存哈希）。
     */
    public ApiKey issueKey(String keyId, String holder, boolean approved, String secretHash)
            throws RejectedException {
        if (!approved) {
            throw new RejectedException(RejectedException.Reason.KEY_NOT_APPROVED);
        }
        if (repository.findKey(keyId).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        ApiKey key = new ApiKey(keyId, holder,
                Objects.requireNonNull(secretHash, "secretHash"), false, now);
        repository.putKey(key);
        return key;
    }

    /**
     * 验签（反例：签名不符拒——SIGNATURE_INVALID；已撤销拒——KEY_REVOKED）。
     */
    public void verify(String keyId, String signature) throws RejectedException {
        ApiKey key = repository.findKey(keyId)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (key.revoked()) {
            throw new RejectedException(RejectedException.Reason.KEY_REVOKED);
        }
        if (signature == null || !signature.equals(key.secretHash())) {
            throw new RejectedException(RejectedException.Reason.SIGNATURE_INVALID);
        }
    }

    /** 撤销 Key。 */
    public ApiKey revokeKey(String keyId) throws RejectedException {
        ApiKey key = repository.findKey(keyId)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        ApiKey revoked = new ApiKey(key.keyId(), key.holder(), key.secretHash(), true,
                key.issuedAt());
        repository.putKey(revoked);
        return revoked;
    }

    /**
     * Webhook 投递（反例：重放幂等——同 deliveryId 返回原状态；外部不可达→DEGRADED
       落库不丢失内部业务事实——可重投）。
     *
     * <p>渠道模拟：reachable=false＝外部不可达（测试钩子注入）。
     */
    public WebhookDelivery deliverWebhook(String deliveryId, String eventRef,
            String endpoint, boolean reachable) {
        Optional<WebhookDelivery> existing = repository.findDelivery(deliveryId);
        if (existing.isPresent()) {
            return existing.get();  // 重放幂等
        }
        String state = reachable ? "SENT" : "DEGRADED";
        WebhookDelivery delivery = new WebhookDelivery(deliveryId, eventRef, endpoint,
                state, now);
        repository.putDelivery(delivery);  // 降级也落库——内部业务事实不丢失
        return delivery;
    }

    /** 重投（DEGRADED→SENT；幂等）。 */
    public WebhookDelivery redeliver(String deliveryId, boolean reachable)
            throws RejectedException {
        WebhookDelivery current = repository.findDelivery(deliveryId)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (current.state().equals("SENT")) {
            return current;  // 幂等
        }
        WebhookDelivery next = new WebhookDelivery(current.deliveryId(), current.eventRef(),
                current.endpoint(), reachable ? "SENT" : "DEGRADED", now);
        repository.putDelivery(next);
        return next;
    }

    /**
     * 外部缺陷接收端口（缺陷域实现——横切不直接依赖 testing 包，端口反转）。
     * 返回内部缺陷编号。
     */
    public interface DefectSinkPort {
        String createDefect(String title, String severity, String sourceRef, String projectCode, String reporter);
    }

    /**
     * 外部缺陷同步接收（FR-M05「外部缺陷同步」：验签前置→重放幂等→经端口建内部缺陷）。
     *
     * <p>反例：验签失败拒（先 verify）；重放幂等（同 externalRef 返回原缺陷编号）；
       未配置缺陷接收端（defectSink=null）拒绝——SYNC_SINK_MISSING。
     */
    public String receiveExternalDefect(String externalRef, String keyId, String signature,
            String title, String severity, String projectCode) throws RejectedException {
        verifyHmac(keyId, externalRef + "|" + title, signature);  // 验签前置（HMAC 口径）
        // 重放幂等：externalRef 已同步过返回原缺陷编号
        Optional<WebhookDelivery> prior = repository.findDelivery("EXT-" + externalRef);
        if (prior.isPresent()) {
            return prior.get().state();
        }
        if (defectSink == null) {
            throw new RejectedException(RejectedException.Reason.NOT_FOUND,
                    "缺陷接收端未配置，同步拒");
        }
        String defectCode = defectSink.createDefect(title, severity, externalRef, projectCode, "external");
        // 同步留痕（state=缺陷编号——降级口径复用：事实落库不丢失）
        repository.putDelivery(new WebhookDelivery("EXT-" + externalRef, externalRef,
                "defect-sync", defectCode, now));
        return defectCode;
    }

    /**
     * HMAC-SHA256 签名（payload＋secret→十六进制签名——签名口径强度对齐）。
     */
    public static String hmacSha256(String payload, String secret) {
        try {
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    "HmacSHA256"));
            byte[] hash = mac.doFinal(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException | java.security.InvalidKeyException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 验签（HMAC 口径：signature＝hmacSha256(payload, secret)——签名失败拒绝强度对齐）。
     */
    public void verifyHmac(String keyId, String payload, String signature) throws RejectedException {
        ApiKey key = repository.findKey(keyId)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (key.revoked()) {
            throw new RejectedException(RejectedException.Reason.KEY_REVOKED);
        }
        if (signature == null || !signature.equals(hmacSha256(payload, key.secretHash()))) {
            throw new RejectedException(RejectedException.Reason.SIGNATURE_INVALID);
        }
    }
}
