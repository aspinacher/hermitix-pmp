package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.mgmt.DeliveryService;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-37：投递域 jpa 模式 H2 往返（投递落库/按收件人过滤/订阅判定）。
 */
@SpringBootTest(properties = "hermitix.persistence.delivery=jpa")
class DeliveryJpaAdapterIT {

    @Autowired
    private DeliveryJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：投递域 H2 往返（落库/过滤/订阅缺省全订阅）")
    void deliveryRoundTrip() {
        DeliveryService.Delivery delivery = new DeliveryService.Delivery("DL-J",
                "EVT-J", "zhangqm", "EMAIL", "SENT", Instant.parse("2026-12-07T10:00:00Z"));
        adapter.putDelivery(delivery);
        assertEquals("SENT", adapter.findDelivery("DL-J").orElseThrow().state());
        assertEquals(1, adapter.deliveries("zhangqm").size());
        assertTrue(adapter.deliveries("lisi").isEmpty());
        // 订阅判定（空表缺省全订阅——与 memory 口径一致）
        assertTrue(adapter.subscribed("zhangqm", "CASE_CREATED"));
    }
}
