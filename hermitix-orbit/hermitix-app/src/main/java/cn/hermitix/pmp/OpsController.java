package cn.hermitix.pmp;

import cn.hermitix.pmp.mgmt.AuditService;
import cn.hermitix.pmp.mgmt.OpsService;
import cn.hermitix.pmp.mgmt.OpsService.DiagRule;
import cn.hermitix.pmp.mgmt.OpsService.Incident;
import cn.hermitix.pmp.mgmt.OpsService.RejectedException;
import cn.hermitix.pmp.mgmt.OpsService.Repository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 运维值班 API（QA-11 切片；FR-M17：诊断规则/资源池动作/值班事件）。
 */
@RestController
@RequestMapping("/api/v1/mgmt/ops")
public class OpsController {
    private final InMemoryOpsRepository repository = new InMemoryOpsRepository();
    private final InMemoryOpsAuditRepository auditRepo = new InMemoryOpsAuditRepository();
    private final OpsService service;
    private final AuthController authController;

    public OpsController(AuthController authController,
            org.springframework.beans.factory.ObjectProvider<AuditService.Repository> jpaAudit,
            org.springframework.beans.factory.ObjectProvider<OpsService.Repository> jpaOps) {
        this.authController = authController;
        AuditService.Repository jpa = jpaAudit.getIfAvailable();
        AuditService.Repository auditEffective = jpa != null ? jpa : auditRepo;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        OpsService.Repository jpaOpsRepo = jpaOps.getIfAvailable();
        OpsService.Repository opsEffective = jpaOpsRepo != null ? jpaOpsRepo : repository;
        this.service = new OpsService(opsEffective, new AuditService(auditEffective));
    }

    static final class InMemoryOpsRepository implements Repository {
        private final List<DiagRule> rules = new java.util.ArrayList<>();
        private final Map<String, List<String>> pools = new java.util.LinkedHashMap<>();
        private final List<Incident> incidents = new java.util.ArrayList<>();

        @Override
        public List<DiagRule> rules() {
            return List.copyOf(rules);
        }

        @Override
        public void putRule(DiagRule rule) {
            rules.add(rule);
        }

        @Override
        public List<String> pool(String poolName) {
            return pools.getOrDefault(poolName, List.of());
        }

        @Override
        public void putPool(String poolName, List<String> resourceCodes) {
            pools.put(poolName, resourceCodes);
        }

        @Override
        public List<Incident> incidents() {
            return List.copyOf(incidents);
        }

        @Override
        public void putIncident(Incident incident) {
            incidents.removeIf(i -> i.code().equals(incident.code()));
            incidents.add(incident);
        }
    }

    static final class InMemoryOpsAuditRepository implements AuditService.Repository {
        private final List<AuditService.AuditEntry> data = new java.util.ArrayList<>();

        @Override
        public List<AuditService.AuditEntry> entries() {
            return List.copyOf(data);
        }

        @Override
        public void put(AuditService.AuditEntry entry) {
            data.add(entry);
        }

        @Override
        public int purgeByObject(String objectType, String objectCode) {
            return 0;
        }
    }

    public record RuleRequest(String code, String condition, int priority, String action) {
    }

    public record PoolRequest(String poolName, List<String> resourceCodes) {
    }

    public record ActionRequest(String poolName, String resourceCode, String action) {
    }

    public record IncidentRequest(String code, String summary, String level) {
    }

    public record DispatchRequest(String code, String assignee) {
    }

    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", "会话无效或已过期"));
    }

    private ResponseEntity<?> conflict(RejectedException failure) {
        String message = switch (failure.reason()) {
            case RULE_CONFLICT -> "同优先级同条件诊断规则冲突，禁止覆盖";
            case LEVEL_DOWNGRADE -> "事件等级只升不降";
            case ILLEGAL_TRANSITION -> "事件状态流转不被允许";
            case DUPLICATE -> "对象已存在";
            case NOT_FOUND -> "对象不存在";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @PostMapping("/rules")
    public ResponseEntity<?> addRule(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody RuleRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        try {
            DiagRule rule = service.addRule(request.code(), request.condition(),
                    request.priority(), request.action(), user);
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("code", rule.code()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/actions")
    public ResponseEntity<?> runAction(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody ActionRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        try {
            service.runAction(request.poolName(), request.resourceCode(),
                    request.action(), user);
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("pool", request.poolName(), "resource", request.resourceCode()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/pools")
    public ResponseEntity<?> definePool(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody PoolRequest request) {
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        List<String> resources = service.definePool(request.poolName(),
                request.resourceCodes());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Map.of("pool", request.poolName(), "resources", resources));
    }

    @PostMapping("/incidents")
    public ResponseEntity<?> createIncident(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody IncidentRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        try {
            service.openIncident(request.code(), request.summary(), request.level());
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("code", request.code(), "state", "OPENED"));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/incidents/dispatch")
    public ResponseEntity<?> dispatch(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody DispatchRequest request) {
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        try {
            Incident incident = service.dispatch(request.code(), request.assignee());
            return ResponseEntity.ok(Map.of("code", incident.code(),
                    "state", incident.state(), "assignee", incident.assignee()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/incidents/escalate")
    public ResponseEntity<?> escalate(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody IncidentRequest request) {
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        try {
            Incident incident = service.escalate(request.code(), request.level());
            return ResponseEntity.ok(Map.of("code", incident.code(),
                    "level", incident.level()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/incidents")
    public ResponseEntity<?> incidents(@RequestHeader(value = "Authorization", required = false) String header) {
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        List<Map<String, Object>> items = service.incidents().stream().map(i -> Map.<String, Object>of(
                "code", i.code(), "summary", i.summary(), "level", i.level(),
                "state", i.state(), "assignee", i.assignee() == null ? "" : i.assignee())).toList();
        if (items.isEmpty()) {  // 规则22⑨
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "值班事件为空（数据未初始化）"));
        }
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }
}
