package cn.hermitix.pmp;

import cn.hermitix.pmp.testing.PrecisionService;
import cn.hermitix.pmp.testing.PrecisionService.Recommendation;
import cn.hermitix.pmp.testing.PrecisionService.RejectedException;
import cn.hermitix.pmp.testing.PrecisionService.Repository;
import java.time.Instant;
import java.util.LinkedHashMap;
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
 * 精准测试 API（QA-03 切片；契约与原型 m10-11 推荐集五态机对齐）。
 *
 * <ul>
 *   <li>GET  /api/v1/testing/recommendations —— 推荐集列表；</li>
 *   <li>POST /api/v1/testing/recommendations —— 生成（计算失败 409＋留错误条）；</li>
 *   <li>POST /api/v1/testing/recommendations/{code}/adopt —— 采纳（幂等 IR-03）；</li>
 *   <li>POST /api/v1/testing/recommendations/{code}/rejection —— 驳回（必填意见 IR-10）；</li>
 *   <li>POST /api/v1/testing/recommendations/{code}/stale —— 标记过期。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/testing/recommendations")
public class PrecisionController {
    private final InMemoryPrecisionRepository repository = new InMemoryPrecisionRepository();
    private final PrecisionService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧＋FR-M24 精准测试「记录采纳结果」）。 */
    private final AccessController accessController;

    public PrecisionController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<PrecisionService.Repository> jpaRepo) {
        this.authController = authController;
        this.accessController = accessController;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        PrecisionService.Repository jpa = jpaRepo.getIfAvailable();
        PrecisionService.Repository effective = jpa != null ? jpa : repository;
        this.service = new PrecisionService(effective);
    }

    static final class InMemoryPrecisionRepository implements Repository {
        private final Map<String, Recommendation> data = new LinkedHashMap<>();

        @Override
        public List<Recommendation> recommendations() {
            return List.copyOf(data.values());
        }

        @Override
        public Optional<Recommendation> find(String code) {
            return Optional.ofNullable(data.get(code));
        }

        @Override
        public void put(Recommendation recommendation) {
            data.put(recommendation.code(), recommendation);
        }
    }

    public record GenerateRequest(String code, String changeRef, List<String> caseCodes,
            boolean simulateFailure) {
    }

    public record RejectBody(String reason) {
    }

    private String user(String header) {
        return authController.currentUser(header);
    }

    /**
     * 功能权限判定（FR-M02 接口侧）。
     *
     * <p>口径（FR-M24 精准测试）：查看推荐需 {@code precision:read}；生成推荐需 {@code precision:write}；
     * **采纳／驳回／标陈旧需 {@code precision:adopt}**（推荐处置决策，独立授权以记录采纳结果）。
     * 无权限统一 403＋统一文案。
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
            case ILLEGAL_TRANSITION -> "推荐集状态流转不被允许";
            case REJECT_REQUIRES_COMMENT -> "驳回必须填写意见";
            case STALE_READONLY -> "推荐集已过期，只读（请按新变更重新生成）";
            case DUPLICATE -> "推荐集已存在";
            case GENERATE_FAILED -> failure.detail() == null ? "计算失败" : failure.detail();
            case NOT_FOUND -> "对象不存在";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @GetMapping
    public ResponseEntity<?> list(@RequestHeader(value = "Authorization", required = false) String header) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M24 精准测试）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "precision:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<Map<String, Object>> items = service.recommendations().stream().map(r -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", r.code());
            row.put("changeRef", r.changeRef());
            row.put("status", r.status().label());
            row.put("failNote", r.failNote());
            return row;
        }).toList();
        // 空态语义：推荐集是**按需生成**的派生数据（无变更即无推荐，初始为空是正常业务态）
        // → 200＋空数组；409「数据未初始化」是门禁口径误用于运行时 API（2026-12-08 治理批口径修正，
        // 与风险清单／审计清单／文档树一致）。
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }

    @PostMapping
    public ResponseEntity<?> generate(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody GenerateRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M24 精准测试）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "precision:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Recommendation r = service.generate(request.code(), request.changeRef(),
                    request.caseCodes(), user, () -> !request.simulateFailure());
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("code", r.code(), "status", r.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/{code}/adopt")
    public ResponseEntity<?> adopt(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M24 精准测试）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "precision:adopt");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Recommendation r = service.adopt(code, user);
            return ResponseEntity.ok(Map.of("code", r.code(), "status", r.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/{code}/rejection")
    public ResponseEntity<?> reject(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody RejectBody body) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M24 精准测试）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "precision:adopt");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Recommendation r = service.reject(code, user, body.reason());
            return ResponseEntity.ok(Map.of("code", r.code(), "status", r.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/{code}/stale")
    public ResponseEntity<?> stale(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M24 精准测试）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "precision:adopt");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Recommendation r = service.markStale(code);
            return ResponseEntity.ok(Map.of("code", r.code(), "status", r.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }
}
