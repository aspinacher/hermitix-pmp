package cn.hermitix.pmp.mgmt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import cn.hermitix.pmp.mgmt.DeliveryService.Counts;
import cn.hermitix.pmp.mgmt.DeliveryService.Delivery;
import cn.hermitix.pmp.mgmt.DeliveryService.RejectedException;
import cn.hermitix.pmp.mgmt.DeliveryService.RejectedException.Reason;
import cn.hermitix.pmp.mgmt.DeliveryService.Repository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DeliveryServiceTest {
    private final InMemoryRepository repository = new InMemoryRepository();
    private DeliveryService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, Delivery> data = new LinkedHashMap<>();
        private final Set<String> subscriptions = Set.of("EVT", "FAIL_BROADCAST");  // 订阅 EVT＋渠道故障测试钩子系

        @Override
        public List<Delivery> deliveries(String recipientId) {
            return data.values().stream()
                    .filter(d -> d.recipientId().equals(recipientId)).toList();
        }

        @Override
        public Optional<Delivery> findDelivery(String deliveryId) {
            return Optional.ofNullable(data.get(deliveryId));
        }

        @Override
        public void putDelivery(Delivery delivery) {
            data.put(delivery.id(), delivery);
        }

        @Override
        public boolean subscribed(String recipientId, String eventType) {
            return subscriptions.contains(eventType);
        }
    }

    @BeforeEach
    void setUp() {
        service = new DeliveryService(repository, Instant.parse("2026-12-07T10:00:00Z"));
    }

    @Test
    @DisplayName("反例：订阅规则闸门（未订阅事件类型拒投 NOT_SUBSCRIBED）")
    void unsubscribedRejected() {
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.deliver("D-1", "OTHER-001", "SH-1", "email"));
        assertEquals(Reason.NOT_SUBSCRIBED, failure.reason());
    }

    @Test
    @DisplayName("反例：渠道失败返回稳定错误码（CHANNEL_FAILED）")
    void channelFailedStableCode() {
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.deliver("D-2", "FAIL_BROADCAST-001", "SH-1", "email"));
        assertEquals(Reason.CHANNEL_FAILED, failure.reason());
    }

    @Test
    @DisplayName("正反闭环：投递→重投幂等（不产生第二条）→已读→计数恒等式")
    void idempotentAndCounts() throws Exception {
        Delivery first = service.deliver("D-3", "EVT-001", "SH-1", "email");
        assertEquals("SENT", first.state());
        // 重投幂等
        Delivery again = service.deliver("D-3", "EVT-001", "SH-1", "email");
        assertEquals("SENT", again.state());
        assertEquals(1, repository.deliveries("SH-1").size());  // 不产生第二条
        // 已读
        service.markRead("D-3");
        // 计数恒等式：read+unread=total
        Counts counts = service.counts("SH-1");
        assertEquals(1, counts.total());
        assertEquals(1, counts.read());
        assertEquals(0, counts.unread());
        assertEquals(counts.read() + counts.unread(), counts.total());
    }

    @Test
    @DisplayName("正例：未读计数随投递增长（read+unread=total 恒等）")
    void unreadGrows() throws Exception {
        service.deliver("D-4", "EVT-001", "SH-1", "email");
        service.deliver("D-5", "EVT-001", "SH-1", "im");
        Counts counts = service.counts("SH-1");
        assertEquals(2, counts.total());
        assertEquals(0, counts.read());
        assertEquals(2, counts.unread());
        assertEquals(counts.read() + counts.unread(), counts.total());
    }
}
