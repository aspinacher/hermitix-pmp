package cn.hermitix.pmp;

import cn.hermitix.pmp.access.OpenIntegrationService;
import cn.hermitix.pmp.testing.DefectService;
import cn.hermitix.pmp.access.OpenIntegrationService.ApiKey;
import cn.hermitix.pmp.access.OpenIntegrationService.RejectedException;
import cn.hermitix.pmp.access.OpenIntegrationService.Repository;
import cn.hermitix.pmp.access.OpenIntegrationService.WebhookDelivery;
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
 * 开放集成 API（QA-26 切片；FR-M05 P2：API Key 签发/验签/Webhook 投递/重投）。
 */
@RestController
@RequestMapping("/api/v1/access/open")
public class OpenIntegrationController {
    private final InMemoryOpenRepository repository = new InMemoryOpenRepository();
    private final OpenIntegrationService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧）。 */
    private final AccessController accessController;

    private final InMemoryAutoDefects defectRepo = new InMemoryAutoDefects();

    public OpenIntegrationController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<OpenIntegrationService.Repository> jpaRepo,
            org.springframework.beans.factory.ObjectProvider<DefectService.Repository> jpaDefect) {
        this.authController = authController;
        this.accessController = accessController;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        OpenIntegrationService.Repository jpa = jpaRepo.getIfAvailable();
        OpenIntegrationService.Repository effective = jpa != null ? jpa : repository;
        // 缺陷仓同源接线（QA-54：双消费者共享持久化仓可选）
        DefectService.Repository jpaDef = jpaDefect.getIfAvailable();
        // 端口反转：sink 经 DefectService 建内部缺陷（横切→领域解耦；QA-54 双消费者共享持久化仓可选）
        DefectService defectService = new DefectService(jpaDef != null ? jpaDef : defectRepo);
        this.service = new OpenIntegrationService(effective,
                (title, severity, sourceRef, projectCode, reporter) -> {
                    try {
                        // fromCase 口径复用：来源锚定（sourceCase=externalRef——同步来源保留）
                        DefectService.Defect defect = defectService.fromCase(
                                "DF-EXT-" + sourceRef, sourceRef, title, severity, projectCode, reporter);
                        return defect.code();
                    } catch (DefectService.RejectedException e) {
                        if (e.reason() == DefectService.RejectedException.Reason.DUPLICATE) {
                            // 幂等：重放返回既有编号（同 sourceRef 幂等口径——仅 DUPLICATE 类）
                            return "DF-EXT-" + sourceRef;
                        }
                        // G44：守卫拒绝（PROJECT_REQUIRED 等）不得被幂等吞——上抛经 500 口径暴露
                        throw new IllegalStateException("缺陷转出被领域守卫拒绝: " + e.getMessage(), e);
                    }
                }, java.time.Instant.now());
    }

    InMemoryAutoDefects defectRepository() {
        return defectRepo;
    }

    static final class InMemoryAutoDefects implements DefectService.Repository {
        private final Map<String, DefectService.Defect> data = new java.util.LinkedHashMap<>();

        @Override
        public Optional<DefectService.Defect> find(String code) {
            return Optional.ofNullable(data.get(code));
        }

        @Override
        public void put(DefectService.Defect defect) {
            data.put(defect.code(), defect);
        }

        @Override
        public List<DefectService.Defect> defects() {
            return List.copyOf(data.values());
        }

        @Override
        public void putEvidence(DefectService.Evidence evidence) {
        }

        @Override
        public List<DefectService.Evidence> evidences(String defectCode) {
            return List.of();
        }
    }

    static final class InMemoryOpenRepository implements Repository {
        private final Map<String, ApiKey> keys = new java.util.LinkedHashMap<>();
        private final Map<String, WebhookDelivery> deliveries = new java.util.LinkedHashMap<>();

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

    public record IssueRequest(String keyId, String holder, Boolean approved,
            String secretHash) {
    }

    public record VerifyRequest(String signature) {
    }

    public record DeliverRequest(String deliveryId, String eventRef, String endpoint,
            Boolean reachable) {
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
     * <p>FR-M02 接口侧＋FR-M29 开放集成渠道：查看密钥清单需 openintegration:read；签发/验证/Webhook 投递/重投/缺陷同步需 openintegration:write。无权限统一 403＋统一文案。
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
            case KEY_NOT_APPROVED -> "API Key 未批准，禁止签发";
            case SIGNATURE_INVALID -> "签名校验失败，拒绝访问";
            case KEY_REVOKED -> "API Key 已撤销";
            case DUPLICATE -> "对象已存在";
            case NOT_FOUND -> "对象不存在";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @PostMapping("/keys")
    public ResponseEntity<?> issue(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) IssueRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M29 开放集成渠道：查看密钥清单需 openintegration:read；签发/验证/Webhook 投递/重投/缺陷同步需 openintegration:write。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "openintegration:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.keyId() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            ApiKey key = service.issueKey(request.keyId(), request.holder(),
                    request.approved() != null && request.approved(),
                    request.secretHash());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "keyId", key.keyId(), "revoked", key.revoked()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/keys/{keyId}/verify")
    public ResponseEntity<?> verify(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("keyId") String keyId, @RequestBody(required = false) VerifyRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M29 开放集成渠道：查看密钥清单需 openintegration:read；签发/验证/Webhook 投递/重投/缺陷同步需 openintegration:write。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "openintegration:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            service.verify(keyId, request == null ? null : request.signature());
            return ResponseEntity.ok(Map.of("keyId", keyId, "verified", true));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/webhooks")
    public ResponseEntity<?> deliver(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) DeliverRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M29 开放集成渠道：查看密钥清单需 openintegration:read；签发/验证/Webhook 投递/重投/缺陷同步需 openintegration:write。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "openintegration:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.deliveryId() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        WebhookDelivery delivery = service.deliverWebhook(request.deliveryId(),
                request.eventRef(), request.endpoint(),
                request.reachable() == null || request.reachable());
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "deliveryId", delivery.deliveryId(), "state", delivery.state()));
    }

    @PostMapping("/webhooks/redeliver")
    public ResponseEntity<?> redeliver(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) DeliverRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M29 开放集成渠道：查看密钥清单需 openintegration:read；签发/验证/Webhook 投递/重投/缺陷同步需 openintegration:write。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "openintegration:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.deliveryId() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            WebhookDelivery delivery = service.redeliver(request.deliveryId(),
                    request.reachable() == null || request.reachable());
            return ResponseEntity.ok(Map.of("deliveryId", delivery.deliveryId(),
                    "state", delivery.state()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/keys")
    public ResponseEntity<?> keys(@RequestHeader(value = "Authorization", required = false) String header) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M29 开放集成渠道：查看密钥清单需 openintegration:read；签发/验证/Webhook 投递/重投/缺陷同步需 openintegration:write。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "openintegration:read");
        if (forbidden != null) {
            return forbidden;
        }
        // 明细投影（secretHash 为敏感哈希禁透出——仅 keyId/holder/revoked 可审计字段）。
        List<Map<String, Object>> rows = repository.keys.values().stream().map(k -> {
            Map<String, Object> row = new java.util.LinkedHashMap<>();
            row.put("keyId", k.keyId());
            row.put("holder", k.holder());
            row.put("revoked", k.revoked());
            return row;
        }).toList();
        if (rows.isEmpty()) {  // 规则22⑨
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "API Key 清单为空（数据未初始化）"));
        }
        return ResponseEntity.ok(Map.of("items", rows, "total", rows.size()));
    }

    public record SyncRequest(String externalRef, String keyId, String signature,
            String title, String severity, String projectCode) {
    }

    /**
     * 外部缺陷同步接收（FR-M05「外部缺陷同步」：验签前置→重放幂等→建内部缺陷）。
     */
    @PostMapping("/defect-sync")
    public ResponseEntity<?> syncDefect(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) SyncRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M29 开放集成渠道：查看密钥清单需 openintegration:read；签发/验证/Webhook 投递/重投/缺陷同步需 openintegration:write。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "openintegration:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.externalRef() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            String defectCode = service.receiveExternalDefect(request.externalRef(),
                    request.keyId(), request.signature(), request.title(),
                    request.severity(), request.projectCode());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "externalRef", request.externalRef(), "defectCode", defectCode));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }
}
