package cn.hermitix.pmp;

import cn.hermitix.pmp.testing.SecurityTestService;
import cn.hermitix.pmp.testing.SecurityTestService.RejectedException;
import cn.hermitix.pmp.testing.SecurityTestService.Repository;
import cn.hermitix.pmp.testing.SecurityTestService.SecCaseVersion;
import cn.hermitix.pmp.testing.SecurityTestService.SecRun;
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
 * 安全测试 API（QA-23 切片；FR-M23：用例登记/执行/证据附件管理）。
 */
@RestController
@RequestMapping("/api/v1/testing/security")
public class SecurityTestController {
    private final InMemorySecurityRepository repository = new InMemorySecurityRepository();
    private final SecurityTestService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧＋安全证据留痕）。 */
    private final AccessController accessController;

    public SecurityTestController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<SecurityTestService.Repository> jpaRepo) {
        this.authController = authController;
        this.accessController = accessController;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        SecurityTestService.Repository jpa = jpaRepo.getIfAvailable();
        SecurityTestService.Repository effective = jpa != null ? jpa : repository;
        this.service = new SecurityTestService(effective);
    }

    static final class InMemorySecurityRepository implements Repository {
        private final Map<String, Map<Integer, SecCaseVersion>> cases = new java.util.LinkedHashMap<>();
        private final Map<String, List<SecRun>> runs = new java.util.LinkedHashMap<>();
        private final Map<String, SecRun> runIndex = new java.util.LinkedHashMap<>();
        private final Map<String, List<SecurityTestService.SecEvidence>> evidences = new java.util.LinkedHashMap<>();

        @Override
        public Optional<SecCaseVersion> findCase(String code, int version) {
            return Optional.ofNullable(cases.getOrDefault(code, Map.of()).get(version));
        }

        @Override
        public int latestVersion(String code) {
            return cases.getOrDefault(code, Map.of()).keySet().stream()
                    .mapToInt(Integer::intValue).max().orElse(0);
        }

        @Override
        public void putCase(SecCaseVersion secCase) {
            cases.computeIfAbsent(secCase.code(), k -> new java.util.LinkedHashMap<>())
                    .put(secCase.version(), secCase);
        }

        @Override
        public List<SecRun> runs(String caseCode) {
            return List.copyOf(runs.getOrDefault(caseCode, List.of()));
        }

        @Override
        public void putRun(SecRun run) {
            runs.computeIfAbsent(run.caseCode(), k -> new java.util.ArrayList<>()).add(run);
            runIndex.put(run.id(), run);
        }

        @Override
        public Optional<SecRun> findRun(String runId) {
            return Optional.ofNullable(runIndex.get(runId));
        }

        @Override
        public void putEvidence(SecurityTestService.SecEvidence evidence) {
            evidences.computeIfAbsent(evidence.runId(), k -> new java.util.ArrayList<>()).add(evidence);
        }

        @Override
        public List<SecurityTestService.SecEvidence> evidences(String runId) {
            return List.copyOf(evidences.getOrDefault(runId, List.of()));
        }
    }

    public record SaveCaseRequest(String code, String carrier, String script) {
    }

    public record RunRequest(String id, String carrier, String verdict, String finding) {
    }

    public record EvidenceRequest(String id, String fileName, String contentRef) {
    }

    /**
     * 功能权限判定（FR-M02 接口侧）。
     *
     * <p>口径（安全专项）：查看用例版本/证据/执行记录需 {@code security:read}；维护用例/执行/挂证据需 {@code security:write}（写入均留痕）。无权限统一 403＋统一文案。
     */
    private ResponseEntity<?> forbiddenIfNoPermission(String user, String permissionCode) {
        if (accessController.decide(user, permissionCode).allowed()) {
            return null;
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Map.of("message", "无权限执行该操作"));
    }

    /**
     * 解析会话用户（其余控制器同款辅助；无会话返回 null）。
     */
    private String user(String header) {
        return authController.currentUser(header);
    }

    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", "会话无效或已过期"));
    }

    private ResponseEntity<?> conflict(RejectedException failure) {
        String message = switch (failure.reason()) {
            case RUN_NOT_FOUND -> "执行记录不存在，证据禁孤立";
            case CASE_NOT_FOUND -> "安全用例未登记";
            case NOT_FOUND -> "对象不存在";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @PostMapping
    public ResponseEntity<?> saveCase(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) SaveCaseRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋安全证据留痕）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "security:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.code() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        SecCaseVersion secCase = service.saveCase(request.code(), request.carrier(),
                request.script(), user);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "code", secCase.code(), "version", secCase.version()));
    }

    @GetMapping("/{code}/versions")
    public ResponseEntity<?> version(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestParam(value = "v", required = false) Integer v) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋安全证据留痕）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "security:read");
        if (forbidden != null) {
            return forbidden;
        }
        int target = v == null ? latestVersion(code) : v;
        return service.caseVersion(code, target)
                .map(c -> ResponseEntity.ok(Map.<String, Object>of("code", c.code(),
                        "version", c.version(), "carrier", c.carrier())))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of("message", "对象不存在")));
    }

    private int latestVersion(String code) {
        // 版本自增口径与 service 一致：逐版本探测（InMemory 仓无 latest 端口——经 caseVersion 反查）
        int v = 0;
        while (service.caseVersion(code, v + 1).isPresent()) {
            v++;
        }
        return v;
    }

    @PostMapping("/{code}/runs")
    public ResponseEntity<?> run(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody(required = false) RunRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋安全证据留痕）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "security:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.id() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            SecRun run = service.run(request.id(), code, request.carrier(),
                    request.verdict(), request.finding());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "id", run.id(), "caseVersion", run.caseVersion(),
                    "verdict", run.verdict()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/runs/{runId}/evidences")
    public ResponseEntity<?> evidence(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("runId") String runId, @RequestBody(required = false) EvidenceRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋安全证据留痕）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "security:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.id() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            SecurityTestService.SecEvidence evidence = service.attach(request.id(), runId,
                    request.fileName(), request.contentRef());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "id", evidence.id(), "run", evidence.runId()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/runs/{runId}/evidences")
    public ResponseEntity<?> evidences(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("runId") String runId) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋安全证据留痕）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "security:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<SecurityTestService.SecEvidence> evidences = service.evidences(runId);
        return ResponseEntity.ok(Map.of("items", evidences.size(), "total", evidences.size()));
    }

    @GetMapping("/{code}/runs")
    public ResponseEntity<?> runs(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋安全证据留痕）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "security:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<Map<String, Object>> rows = service.runs(code).stream().map(r -> {
            Map<String, Object> row = new java.util.LinkedHashMap<>();
            row.put("id", r.id());
            row.put("caseCode", r.caseCode());
            row.put("caseVersion", r.caseVersion());
            row.put("carrier", r.carrier().name());
            row.put("verdict", r.verdict() == null ? "" : r.verdict());
            return row;
        }).toList();
        // 空态语义：运行时 API 空列表＝正常业务态（200＋空）。
        return ResponseEntity.ok(Map.of("items", rows, "total", rows.size()));
    }
}
