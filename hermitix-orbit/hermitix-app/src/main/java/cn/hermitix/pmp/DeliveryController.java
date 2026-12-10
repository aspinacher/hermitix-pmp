package cn.hermitix.pmp;

import cn.hermitix.pmp.mgmt.DeliveryService;
import cn.hermitix.pmp.mgmt.DeliveryService.Counts;
import cn.hermitix.pmp.mgmt.DeliveryService.Delivery;
import cn.hermitix.pmp.mgmt.DeliveryService.RejectedException;
import cn.hermitix.pmp.mgmt.DeliveryService.Repository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 通知投递 API（QA-12 切片；FR-M04：投递/已读/未读计数；订阅规则闸门）。
 */
@RestController
@RequestMapping("/api/v1/mgmt/delivery")
public class DeliveryController {
    private final InMemoryDeliveryRepository repository = new InMemoryDeliveryRepository();
    private final DeliveryService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧）。 */
    private final AccessController accessController;

    public DeliveryController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<DeliveryService.Repository> jpaRepo) {
        this.authController = authController;
        this.accessController = accessController;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        DeliveryService.Repository jpa = jpaRepo.getIfAvailable();
        DeliveryService.Repository effective = jpa != null ? jpa : repository;
        this.service = new DeliveryService(effective);
    }

    static final class InMemoryDeliveryRepository implements Repository {
        private final Map<String, Delivery> data = new java.util.LinkedHashMap<>();
        private final Set<String> subscriptions = Set.of("EVT", "FAIL_BROADCAST");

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

    public record DeliverRequest(String id, String eventRef, String recipientId,
            String channel) {
    }

    /**
     * 解析会话用户（其余控制器同款辅助；无会话返回 null）。
     */
    private String user(String header) {
        return authController.currentUser(header);
    }

    /**
     * 功能权限判定（FR-M02 接口侧）。
     *
     * <p>FR-M02 接口侧＋送达个人域：查看送达计数需 delivery:read；投递与已读回执需 delivery:write。无权限统一 403＋统一文案。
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
            case NOT_SUBSCRIBED -> "接收人未订阅该事件类型，拒绝投递";
            case CHANNEL_FAILED -> "渠道投递失败";
            case DUPLICATE -> "投递已存在";
            case NOT_FOUND -> "对象不存在";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @PostMapping
    public ResponseEntity<?> deliver(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) DeliverRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋送达个人域：查看送达计数需 delivery:read；投递与已读回执需 delivery:write。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "delivery:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.id() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            Delivery delivery = service.deliver(request.id(), request.eventRef(),
                    request.recipientId(), request.channel());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "id", delivery.id(), "state", delivery.state()));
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
        // 功能权限判定（FR-M02 接口侧＋送达个人域：查看送达计数需 delivery:read；投递与已读回执需 delivery:write。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "delivery:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Delivery delivery = service.markRead(id);
            return ResponseEntity.ok(Map.of("id", delivery.id(), "state", delivery.state()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/counts")
    public ResponseEntity<?> counts(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestParam("recipient") String recipient) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋送达个人域：查看送达计数需 delivery:read；投递与已读回执需 delivery:write。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "delivery:read");
        if (forbidden != null) {
            return forbidden;
        }
        Counts counts = service.counts(recipient);
        return ResponseEntity.ok(Map.of("total", counts.total(),
                "read", counts.read(), "unread", counts.unread()));
    }
}
