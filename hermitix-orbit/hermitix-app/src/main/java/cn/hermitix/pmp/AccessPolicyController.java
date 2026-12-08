package cn.hermitix.pmp;

import cn.hermitix.pmp.access.AccessPolicyService;
import cn.hermitix.pmp.access.AccessPolicyService.Decision;
import cn.hermitix.pmp.access.AccessPolicyService.Effect;
import cn.hermitix.pmp.access.AccessPolicyService.Policy;
import cn.hermitix.pmp.access.AccessPolicyService.RejectedException;
import cn.hermitix.pmp.access.AccessPolicyService.Repository;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 访问策略 API（QA-19 切片；FR-M29：策略档/判定执行/命中留痕分轨查询）。
 */
@RestController
@RequestMapping("/api/v1/access/policies")
public class AccessPolicyController {
    private final InMemoryPolicyRepository repository = new InMemoryPolicyRepository();
    private final AccessPolicyService service;
    private final AuthController authController;

    public AccessPolicyController(AuthController authController,
            org.springframework.beans.factory.ObjectProvider<AccessPolicyService.Repository> jpaRepo) {
        this.authController = authController;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        AccessPolicyService.Repository jpa = jpaRepo.getIfAvailable();
        AccessPolicyService.Repository effective = jpa != null ? jpa : repository;
        this.service = new AccessPolicyService(effective);
    }

    static final class InMemoryPolicyRepository implements Repository {
        private final Map<String, Policy> policies = new java.util.LinkedHashMap<>();
        private final List<AccessPolicyService.HitRecord> hits = new java.util.ArrayList<>();

        @Override
        public Optional<Policy> findPolicy(String code) {
            return Optional.ofNullable(policies.get(code));
        }

        @Override
        public void putPolicy(Policy policy) {
            policies.put(policy.code(), policy);
        }

        @Override
        public List<Policy> policies() {
            return List.copyOf(policies.values());
        }

        @Override
        public void putHit(AccessPolicyService.HitRecord hit) {
            hits.add(hit);
        }

        @Override
        public List<AccessPolicyService.HitRecord> hits(String policyCode) {
            return hits.stream().filter(h -> h.policyCode().equals(policyCode)).toList();
        }

        @Override
        public int hitCount(String policyCode, String user) {
            return (int) hits.stream()
                    .filter(h -> h.policyCode().equals(policyCode) && h.user().equals(user))
                    .count();
        }
    }

    public record DefineRequest(String code, String resourcePrefix, String timeWindowStart,
            String timeWindowEnd, String ipPrefix, Integer rateLimit, String excludedRole,
            String effect) {
    }

    public record UpdateRequest(String effect) {
    }

    public record EvaluateRequest(String user, String role, String ip) {
    }

    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", "会话无效或已过期"));
    }

    private ResponseEntity<?> conflict(RejectedException failure) {
        String message = switch (failure.reason()) {
            case EFFECTIVE_AT_PENDING -> "策略变更批准时效未到，暂不生效";
            case DUPLICATE -> "策略已存在";
            case NOT_FOUND -> "对象不存在";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @PostMapping
    public ResponseEntity<?> define(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) DefineRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        if (request == null || request.code() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            Policy policy = service.define(request.code(), request.resourcePrefix(),
                    request.timeWindowStart(), request.timeWindowEnd(), request.ipPrefix(),
                    request.rateLimit() == null ? 0 : request.rateLimit(), request.excludedRole(),
                    Effect.valueOf(request.effect()), null, user);
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("code", policy.code()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/{code}/effect")
    public ResponseEntity<?> updateEffect(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody(required = false) UpdateRequest request) {
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        try {
            service.updatePolicy(code, Effect.valueOf(request.effect()), null);
            return ResponseEntity.ok(Map.of("code", code, "effect", request.effect()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/{code}/evaluation")
    public ResponseEntity<?> evaluate(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody(required = false) EvaluateRequest request) {
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        Decision decision = service.evaluate(code,
                request == null ? "anonymous" : request.user(),
                request == null ? null : request.role(),
                request == null ? null : request.ip());
        return ResponseEntity.ok(Map.of("effect", decision.effect().name(),
                "policy", decision.policyCode() == null ? "" : decision.policyCode(),
                "reason", decision.reason()));
    }

    @GetMapping("/{code}/hits")
    public ResponseEntity<?> hits(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        List<AccessPolicyService.HitRecord> hits = service.hits(code);
        return ResponseEntity.ok(Map.of("items", hits.size(), "total", hits.size()));
    }

    @GetMapping
    public ResponseEntity<?> list(@RequestHeader(value = "Authorization", required = false) String header) {
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        List<Policy> policies = service.policies();
        if (policies.isEmpty()) {  // 规则22⑨
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "策略清单为空（数据未初始化）"));
        }
        return ResponseEntity.ok(Map.of("items", policies.size(), "total", policies.size()));
    }
}
