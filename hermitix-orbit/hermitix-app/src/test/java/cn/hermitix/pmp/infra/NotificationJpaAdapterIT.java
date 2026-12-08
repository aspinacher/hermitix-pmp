package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;

import cn.hermitix.pmp.mgmt.NotificationService;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-40：通知域 jpa 模式 H2 往返（通知落库/已读标记回读）。
 */
@SpringBootTest(properties = "hermitix.persistence.notification=jpa")
class NotificationJpaAdapterIT {

    @Autowired
    private NotificationJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：通知域 H2 往返（落库/已读标记 round-trip）")
    void notificationRoundTrip() {
        NotificationService.Notification notification = new NotificationService.Notification(
                "NT-J", "EVT-J", "CH-J", "zhangqm", "EMAIL", "JPA 通知",
                Instant.parse("2026-12-07T10:00:00Z"), false);
        adapter.put(notification);
        assertEquals(false, adapter.notifications().stream()
                .filter(n -> n.id().equals("NT-J")).findFirst().orElseThrow().read());
        // 已读标记回读
        adapter.put(new NotificationService.Notification("NT-J", "EVT-J", "CH-J",
                "zhangqm", "EMAIL", "JPA 通知",
                Instant.parse("2026-12-07T10:00:00Z"), true));
        assertEquals(true, adapter.notifications().stream()
                .filter(n -> n.id().equals("NT-J")).findFirst().orElseThrow().read());
    }
}
