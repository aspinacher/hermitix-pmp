package cn.hermitix.pmp;

import cn.hermitix.pmp.mgmt.NotificationService;
import cn.hermitix.pmp.mgmt.NotificationService.Notification;
import cn.hermitix.pmp.mgmt.NotificationService.RejectedException;
import cn.hermitix.pmp.mgmt.NotificationService.Repository;
import cn.hermitix.pmp.mgmt.NotificationService.StakeholderPort;
import cn.hermitix.pmp.mgmt.CharterService.Stakeholder;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 通知中心 API（MGMT-05 切片；契约与原型 m01-09 对齐）。
 *
 * <ul>
 *   <li>POST /api/v1/mgmt/notifications —— 发送（静音干系人拒）；</li>
 *   <li>POST /api/v1/mgmt/notifications/{id}/read —— 已读回执；</li>
 *   <li>GET  /api/v1/mgmt/notifications —— 全量列表；GET /mine?recipient= —— 按人筛选。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/mgmt/notifications")
public class NotificationController {
    private final InMemoryNotificationRepository repository = new InMemoryNotificationRepository();
    private final InMemoryStakeholderDirectory directory = new InMemoryStakeholderDirectory();
    private final NotificationService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧）。 */
    private final AccessController accessController;

    public NotificationController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<NotificationService.Repository> jpaRepo) {
        this.authController = authController;
        this.accessController = accessController;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        NotificationService.Repository jpa = jpaRepo.getIfAvailable();
        NotificationService.Repository effective = jpa != null ? jpa : this.repository;
        this.directory.seedDemo();
        this.service = new NotificationService(this.directory, effective);
    }

    static final class InMemoryStakeholderDirectory implements StakeholderPort {
        private final Map<String, Stakeholder> data = new java.util.LinkedHashMap<>();

        @Override
        public Optional<Stakeholder> findStakeholder(String id) {
            return Optional.ofNullable(data.get(id));
        }

        void seedDemo() {
            data.put("SH-1", new Stakeholder("SH-1", "CH-01", "甲方代表",
                    "决策人", cn.hermitix.pmp.mgmt.CharterService.Influence.HIGH,
                    "email", true, java.util.Set.of()));
            data.put("SH-M", new Stakeholder("SH-M", "CH-01", "静音代表",
                    "参与人", cn.hermitix.pmp.mgmt.CharterService.Influence.LOW,
                    "im", false, java.util.Set.of()));
        }
    }

    static final class InMemoryNotificationRepository implements Repository {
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

    public record SendRequest(String id, String eventRef, String charterCode,
            String recipientId, String content) {
    }

    private String user(String header) {
        return authController.currentUser(header);
    }

    /**
     * 功能权限判定（FR-M02 接口侧）。
     *
     * <p>FR-M02 接口侧＋通知个人域：查看通知列表需 notification:read；发送与已读回执需 notification:write。无权限统一 403＋统一文案。
     */
    private ResponseEntity<?> forbiddenIfNoPermission(String user, String permissionCode) {
        if (accessController.decide(user, permissionCode).allowed()) {
            return null;
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Map.of("message", "无权限执行该操作"));
    }

    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", "会话无效或已过期"));
    }

    private ResponseEntity<?> conflict(RejectedException failure) {
        String message = switch (failure.reason()) {
            case RECIPIENT_DISABLED -> "接收人已静音，禁止发送（静音≠移除）";
            case NOT_FOUND -> "对象不存在";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @PostMapping
    public ResponseEntity<?> send(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) SendRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋通知个人域：查看通知列表需 notification:read；发送与已读回执需 notification:write。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "notification:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            Notification n = service.send(request.id(), request.eventRef(),
                    request.charterCode(), request.recipientId(), request.content());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "id", n.id(), "channel", n.channel(), "read", n.read()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/{id}/read")
    public ResponseEntity<?> read(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("id") String id) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋通知个人域：查看通知列表需 notification:read；发送与已读回执需 notification:write。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "notification:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Notification n = service.markRead(id);
            return ResponseEntity.ok(Map.of("id", n.id(), "read", n.read()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping
    public ResponseEntity<?> list(@RequestHeader(value = "Authorization", required = false) String header,
            @org.springframework.web.bind.annotation.RequestParam(value = "recipient", required = false) String recipient) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋通知个人域：查看通知列表需 notification:read；发送与已读回执需 notification:write。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "notification:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<Notification> items = recipient == null ? service.notifications()
                : service.notificationsFor(recipient);
        List<Map<String, Object>> rows = items.stream().map(n -> {
            Map<String, Object> row = new java.util.LinkedHashMap<>();
            row.put("id", n.id());
            row.put("eventRef", n.eventRef());
            row.put("recipientId", n.recipientId());
            row.put("channel", n.channel());
            row.put("read", n.read());
            return row;
        }).toList();
        return ResponseEntity.ok(Map.of("items", rows, "total", rows.size()));
    }
}
