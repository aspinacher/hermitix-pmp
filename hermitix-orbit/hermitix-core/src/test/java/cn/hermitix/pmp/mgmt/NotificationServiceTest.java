package cn.hermitix.pmp.mgmt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.mgmt.CharterService.Influence;
import cn.hermitix.pmp.mgmt.CharterService.Stakeholder;
import cn.hermitix.pmp.mgmt.NotificationService.Notification;
import cn.hermitix.pmp.mgmt.NotificationService.RejectedException;
import cn.hermitix.pmp.mgmt.NotificationService.RejectedException.Reason;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NotificationServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final InMemoryStakeholders stakeholders = new InMemoryStakeholders();
    private final InMemoryNotifications notifications = new InMemoryNotifications();
    private NotificationService service;

    private static final class InMemoryStakeholders implements NotificationService.StakeholderPort {
        private final Map<String, Stakeholder> data = new LinkedHashMap<>();

        @Override
        public Optional<Stakeholder> findStakeholder(String id) {
            return Optional.ofNullable(data.get(id));
        }
    }

    private static final class InMemoryNotifications implements NotificationService.Repository {
        private final List<Notification> data = new java.util.ArrayList<>();

        @Override
        public List<Notification> notifications() {
            return List.copyOf(data);
        }

        @Override
        public void put(Notification notification) {
            data.removeIf(n -> n.id().equals(notification.id()));
            data.add(notification);
        }
    }

    @BeforeEach
    void setUp() {
        stakeholders.data.put("SH-1", new Stakeholder("SH-1", "CH-01", "甲方代表",
                "决策人", Influence.HIGH, "email", true, Set.of()));
        stakeholders.data.put("SH-M", new Stakeholder("SH-M", "CH-01", "静音代表",
                "参与人", Influence.LOW, "im", false, Set.of()));
        service = new NotificationService(stakeholders, notifications, NOW);
    }

    @Test
    @DisplayName("正例：发送通知（锚定事件＋接收人＋渠道来自干系人）")
    void sendNotification() throws Exception {
        Notification n = service.send("N-1", "EVT-001", "CH-01", "SH-1", "需求基线已建立");
        assertEquals("email", n.channel());  // 渠道来自干系人
        assertFalse(n.read());
        assertEquals(1, service.notifications().size());
    }

    @Test
    @DisplayName("反例：静音干系人拒收新通知（RECIPIENT_DISABLED——静音≠移除的镜像）")
    void mutedStakeholderRejected() {
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.send("N-2", "EVT-001", "CH-01", "SH-M", "x"));
        assertEquals(Reason.RECIPIENT_DISABLED, failure.reason());
        assertTrue(service.notifications().isEmpty());  // 未落任何记录
    }

    @Test
    @DisplayName("反例：无事件引用拒（禁无事件空通知）")
    void noEventRefRejected() {
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.send("N-3", "  ", "CH-01", "SH-1", "x"));
        assertEquals(Reason.NOT_FOUND, failure.reason());
    }

    @Test
    @DisplayName("正反闭环：已读回执（唯一可变位——read 后内容不变）")
    void markReadKeepsContent() throws Exception {
        service.send("N-4", "EVT-001", "CH-01", "SH-1", "需求基线已建立");
        Notification read = service.markRead("N-4");
        assertTrue(read.read());
        assertEquals("需求基线已建立", read.content());  // 内容不变
        assertEquals(1, service.notifications().size());
        RejectedException missing = assertThrows(RejectedException.class,
                () -> service.markRead("N-NO"));
        assertEquals(Reason.NOT_FOUND, missing.reason());
    }

    @Test
    @DisplayName("正例：按干系人筛选通知列表")
    void filterByRecipient() throws Exception {
        service.send("N-5", "EVT-001", "CH-01", "SH-1", "第一条");
        assertEquals(1, service.notificationsFor("SH-1").size());
        assertTrue(service.notificationsFor("SH-NO").isEmpty());
    }
}
