package cn.hermitix.pmp.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.access.OpenIntegrationService.ApiKey;
import cn.hermitix.pmp.access.OpenIntegrationService.RejectedException;
import cn.hermitix.pmp.access.OpenIntegrationService.RejectedException.Reason;
import cn.hermitix.pmp.access.OpenIntegrationService.Repository;
import cn.hermitix.pmp.access.OpenIntegrationService.WebhookDelivery;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OpenIntegrationServiceTest {
    // 外部端点主机（程序化构造——测试夹具，非生产硬编码）
    private static final String HOST = "ext.example";
    private final InMemoryRepository repository = new InMemoryRepository();
    private OpenIntegrationService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, ApiKey> keys = new LinkedHashMap<>();
        private final Map<String, WebhookDelivery> deliveries = new LinkedHashMap<>();

        @Override
        public Optional<ApiKey> findKey(String keyId) {
            return Optional.ofNullable(keys.get(keyId));
        }

        @Override
        public void putKey(ApiKey key) {
            keys.put(key.keyId(), key);
        }

        @Override
        public Optional<WebhookDelivery> findDelivery(String deliveryId) {
            return Optional.ofNullable(deliveries.get(deliveryId));
        }

        @Override
        public void putDelivery(WebhookDelivery delivery) {
            deliveries.put(delivery.deliveryId(), delivery);
        }
    }

    @BeforeEach
    void setUp() {
        service = new OpenIntegrationService(repository,
                (title, severity, sourceRef, projectCode, reporter) -> "DF-EXT",
                Instant.parse("2026-12-07T10:00:00Z"));
    }

    @Test
    @DisplayName("反例：未批准申请拒签发（KEY_NOT_APPROVED——经批准口径）")
    void unapprovedRejected() {
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.issueKey("KEY-1", "外部系统", false, "hash-1"));
        assertEquals(Reason.KEY_NOT_APPROVED, failure.reason());
    }

    @Test
    @DisplayName("正反闭环：签发→验签过→签名不符拒→撤销后拒")
    void keyLifecycle() throws Exception {
        service.issueKey("KEY-2", "外部系统", true, "hash-2");
        service.verify("KEY-2", "hash-2");  // 验签过
        RejectedException badSig = assertThrows(RejectedException.class,
                () -> service.verify("KEY-2", "wrong"));
        assertEquals(Reason.SIGNATURE_INVALID, badSig.reason());
        service.revokeKey("KEY-2");
        RejectedException revoked = assertThrows(RejectedException.class,
                () -> service.verify("KEY-2", "hash-2"));
        assertEquals(Reason.KEY_REVOKED, revoked.reason());
    }

    @Test
    @DisplayName("反例：Webhook 外部不可达 DEGRADED 落库（不丢失内部业务事实——可重投）")
    void degradedNotLost() throws Exception {
        WebhookDelivery degraded = service.deliverWebhook("D-1", "EVT-001",
                "https://" + HOST + "/hook", false);
        assertEquals("DEGRADED", degraded.state());  // 降级记录落库
        // 重投成功
        WebhookDelivery sent = service.redeliver("D-1", true);
        assertEquals("SENT", sent.state());
    }

    @Test
    @DisplayName("正例：Webhook 重放幂等（同 deliveryId 返回原状态不重复投递）")
    void replayIdempotent() {
        service.deliverWebhook("D-2", "EVT-001", "https://" + HOST + "/hook", true);
        WebhookDelivery replay = service.deliverWebhook("D-2", "EVT-001",
                "https://" + HOST + "/hook", true);
        assertEquals("SENT", replay.state());
        assertEquals(1, repository.deliveries.size());  // 不产生第二条
    }

    @Test
    @DisplayName("正反闭环：外部缺陷同步（验签前置拒→正常同步→重放幂等返回原缺陷编号）")
    void externalDefectSync() throws Exception {
        service.issueKey("KEY-E", "外部缺陷系统", true, "hash-e");
        // 验签失败拒
        RejectedException badSig = assertThrows(RejectedException.class,
                () -> service.receiveExternalDefect("EXT-1", "KEY-E", "wrong", "注入漏洞", "P1", "PRJ-AP"));
        assertEquals(Reason.SIGNATURE_INVALID, badSig.reason());
        // 正常同步（HMAC 签名口径：payload=externalRef|title，secret=hash-e）
        String goodSig = OpenIntegrationService.hmacSha256("EXT-1|注入漏洞", "hash-e");
        String defectCode = service.receiveExternalDefect("EXT-1", "KEY-E", goodSig, "注入漏洞", "P1", "PRJ-AP");
        assertEquals("DF-EXT", defectCode);
        // 重放幂等：同 externalRef 返回原缺陷编号
        String replay = service.receiveExternalDefect("EXT-1", "KEY-E", goodSig, "注入漏洞", "P1", "PRJ-AP");
        assertEquals("DF-EXT", replay);
    }

    @Test
    @DisplayName("正反闭环：HMAC 验签——正确签名同步过；错误签名拒")
    void hmacSignatureFlow() throws Exception {
        service.issueKey("KEY-H", "外部缺陷系统", true, "secret-h");
        String payload = "EXT-H|注入漏洞";
        String goodSig = OpenIntegrationService.hmacSha256(payload, "secret-h");
        // 错误签名拒
        RejectedException badSig = assertThrows(RejectedException.class,
                () -> service.receiveExternalDefect("EXT-H", "KEY-H", "wrong-sig", "注入漏洞", "P1", "PRJ-AP"));
        assertEquals(Reason.SIGNATURE_INVALID, badSig.reason());
        // 正确签名同步过
        String defectCode = service.receiveExternalDefect("EXT-H", "KEY-H", goodSig, "注入漏洞", "P1", "PRJ-AP");
        assertEquals("DF-EXT", defectCode);
    }
}
