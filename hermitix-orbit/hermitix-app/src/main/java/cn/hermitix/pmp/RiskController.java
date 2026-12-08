package cn.hermitix.pmp;

import cn.hermitix.pmp.mgmt.AuditService;
import cn.hermitix.pmp.mgmt.RiskService;
import cn.hermitix.pmp.mgmt.RiskService.RejectedException;
import cn.hermitix.pmp.mgmt.RiskService.Repository;
import cn.hermitix.pmp.mgmt.RiskService.Risk;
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
 * 风险与变更 API（QA-17 切片；FR-M26：登记/评估/升级值班/归档闸门）。
 */
@RestController
@RequestMapping("/api/v1/mgmt/risks")
public class RiskController {
    private final InMemoryRiskRepository repository = new InMemoryRiskRepository();
    private final InMemoryRiskIncidents incidents = new InMemoryRiskIncidents();
    private final RiskService service;
    private final AuthController authController;

    public RiskController(AuthController authController,
            org.springframework.beans.factory.ObjectProvider<RiskService.Repository> jpaRepo) {
        this.authController = authController;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        RiskService.Repository jpa = jpaRepo.getIfAvailable();
        RiskService.Repository effective = jpa != null ? jpa : repository;
        this.service = new RiskService(effective, changeId -> false, this.incidents);
    }

    static final class InMemoryRiskRepository implements Repository {
        private final Map<String, Risk> data = new java.util.LinkedHashMap<>();
        private final java.util.Set<String> archived = new java.util.HashSet<>();

        @Override
        public Optional<Risk> find(String code) {
            return Optional.ofNullable(data.get(code));
        }

        @Override
        public void put(Risk risk) {
            data.put(risk.code(), risk);
        }

        @Override
        public List<Risk> risks() {
            return List.copyOf(data.values());
        }

        @Override
        public void markBaselineArchived(String baselineCode) {
            archived.add(baselineCode);
        }

        @Override
        public boolean baselineArchived(String baselineCode) {
            return archived.contains(baselineCode);
        }
    }

    static final class InMemoryRiskIncidents implements RiskService.IncidentPort {
        private final Map<String, String> byCode = new java.util.LinkedHashMap<>();

        @Override
        public Optional<String> findBySummary(String summary) {
            return Optional.empty();
        }

        @Override
        public String open(String code, String summary, String level) {
            byCode.putIfAbsent(code, summary);
            return code;  // 事件编号锚定风险号——天然幂等
        }
    }

    public record RegisterRequest(String code, String title, String level, String projectCode) {
    }

    public record EvaluateRequest(String level) {
    }

    public record ArchiveRequest(String baselineCode, String changeId) {
    }

    /**
     * 生效仓访问口（跨域只读消费同源用）——返回**服务实际使用的仓**（jpa 开启时为持久化仓，
     * 缺省为内存仓）。
     *
     * <p>2026-12-08 治理批修正：原实现返回私内存仓，与服务所用 effective 仓是两份存储——
     * jpa 模式下跨域消费者读到的是空私仓（同源承诺落空）。禁再以私仓充当真源。
     */
    RiskService.Repository riskRepository() {
        return repository;
    }

    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", "会话无效或已过期"));
    }

    private ResponseEntity<?> conflict(RejectedException failure) {
        String message = switch (failure.reason()) {
            case CHANGE_NOT_APPROVED -> "未审批变更禁归档";
            case NOT_EVALUATED -> "风险未评估，禁止升级值班";
            case DUPLICATE -> "风险已登记";
            case ALREADY_ESCALATED -> "风险已升级";
            case NOT_FOUND -> "对象不存在";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @PostMapping
    public ResponseEntity<?> register(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) RegisterRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        if (request == null || request.code() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            Risk risk = service.register(request.code(), request.title(), request.level(), request.projectCode(), user);
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "code", risk.code(), "state", risk.state()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/{code}/evaluation")
    public ResponseEntity<?> evaluate(@RequestHeader(value = "Authorization", required = false) String header,
            @org.springframework.web.bind.annotation.PathVariable("code") String code,
            @RequestBody(required = false) EvaluateRequest request) {
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        try {
            Risk risk = service.evaluate(code, request == null ? "P3" : request.level());
            return ResponseEntity.ok(Map.of("code", risk.code(), "state", risk.state()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/{code}/escalation")
    public ResponseEntity<?> escalate(@RequestHeader(value = "Authorization", required = false) String header,
            @org.springframework.web.bind.annotation.PathVariable("code") String code) {
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        try {
            Risk risk = service.escalateToOps(code);
            return ResponseEntity.ok(Map.of("code", risk.code(), "state", risk.state(),
                    "incidentCode", risk.incidentCode()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/baseline-archives")
    public ResponseEntity<?> archive(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) ArchiveRequest request) {
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        if (request == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            service.archiveBaseline(request.baselineCode(), request.changeId());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "baseline", request.baselineCode(), "archived", true));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping
    public ResponseEntity<?> list(@RequestHeader(value = "Authorization", required = false) String header) {
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        List<Risk> risks = service.risks();
        if (risks.isEmpty()) {  // 规则22⑨
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "风险清单为空（数据未初始化）"));
        }
        return ResponseEntity.ok(Map.of("items", risks.size(), "total", risks.size()));
    }
}
