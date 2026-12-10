package cn.hermitix.pmp;

import cn.hermitix.pmp.release.StubService;
import cn.hermitix.pmp.release.StubService.MatchRule;
import cn.hermitix.pmp.release.StubService.RejectedException;
import cn.hermitix.pmp.release.StubService.Repository;
import cn.hermitix.pmp.release.StubService.StubInstance;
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
 * 挡板联调 API（QA-25 切片；FR-M16：实例/规则/热加载/运行态）。
 */
@RestController
@RequestMapping("/api/v1/release/stubs")
public class StubController {
    private final InMemoryStubRepository repository = new InMemoryStubRepository();
    private final StubService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧）。 */
    private final AccessController accessController;

    public StubController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<StubService.Repository> jpaRepo) {
        this.authController = authController;
        this.accessController = accessController;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        StubService.Repository jpa = jpaRepo.getIfAvailable();
        StubService.Repository effective = jpa != null ? jpa : repository;
        this.service = new StubService(effective);
    }

    static final class InMemoryStubRepository implements Repository {
        private final Map<String, StubInstance> stubs = new java.util.LinkedHashMap<>();
        private final Map<String, List<MatchRule>> rules = new java.util.LinkedHashMap<>();

        @Override
        public Optional<StubInstance> findStub(String code) {
            return Optional.ofNullable(stubs.get(code));
        }

        @Override
        public void putStub(StubInstance instance) {
            stubs.put(instance.code(), instance);
        }

        @Override
        public List<MatchRule> rules(String stubCode) {
            return List.copyOf(rules.getOrDefault(stubCode, List.of()));
        }

        @Override
        public void replaceRules(String stubCode, List<MatchRule> newRules) {
            rules.put(stubCode, List.copyOf(newRules));
        }
    }

    public record RegisterRequest(String code, String name) {
    }

    public record RuleRequest(String id, String txType, String matchCondition,
            String responseTemplate) {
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
     * <p>FR-M02 接口侧＋FR-M16 挡板联调：查看匹配规则需 stub:read；注册/启动/停机/热加载需 stub:write（运行态变更均留痕）。无权限统一 403＋统一文案。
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
            case ALREADY_RUNNING -> "挡板已在运行，禁止重复启动";
            case LOAD_FAILED -> failure.detail() == null ? "规则加载失败" : failure.detail();
            case DUPLICATE -> "挡板已登记";
            case RULE_INVALID -> "规则不合格";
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
        // 功能权限判定（FR-M02 接口侧＋FR-M16 挡板联调：查看匹配规则需 stub:read；注册/启动/停机/热加载需 stub:write（运行态变更均留痕）。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "stub:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.code() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            StubInstance instance = service.register(request.code(), request.name(), user);
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "code", instance.code(), "state", instance.state()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/{code}/startup")
    public ResponseEntity<?> start(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M16 挡板联调：查看匹配规则需 stub:read；注册/启动/停机/热加载需 stub:write（运行态变更均留痕）。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "stub:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            StubInstance instance = service.start(code, user);
            return ResponseEntity.ok(Map.of("code", instance.code(), "state", instance.state()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/{code}/shutdown")
    public ResponseEntity<?> stop(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M16 挡板联调：查看匹配规则需 stub:read；注册/启动/停机/热加载需 stub:write（运行态变更均留痕）。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "stub:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            StubInstance instance = service.stop(code, user);
            return ResponseEntity.ok(Map.of("code", instance.code(), "state", instance.state()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/{code}/rules")
    public ResponseEntity<?> hotLoad(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code,
            @RequestBody(required = false) List<RuleRequest> request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M16 挡板联调：查看匹配规则需 stub:read；注册/启动/停机/热加载需 stub:write（运行态变更均留痕）。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "stub:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        List<MatchRule> rules = request.stream()
                .map(r -> new MatchRule(r.id(), r.txType(), r.matchCondition(),
                        r.responseTemplate()))
                .toList();
        try {
            int loaded = service.hotLoad(code, rules);
            return ResponseEntity.ok(Map.of("stub", code, "loaded", loaded));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/{code}/rules")
    public ResponseEntity<?> rules(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M16 挡板联调：查看匹配规则需 stub:read；注册/启动/停机/热加载需 stub:write（运行态变更均留痕）。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "stub:read");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            List<Map<String, Object>> rows = service.rules(code).stream().map(r -> {
                Map<String, Object> row = new java.util.LinkedHashMap<>();
                row.put("id", r.id());
                row.put("txType", r.txType());
                row.put("matchCondition", r.matchCondition());
                row.put("responseTemplate", r.responseTemplate());
                return row;
            }).toList();
            // 空态语义：运行时 API 空列表＝正常业务态（200＋空）。
            return ResponseEntity.ok(Map.of("items", rows, "total", rows.size()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }
}
