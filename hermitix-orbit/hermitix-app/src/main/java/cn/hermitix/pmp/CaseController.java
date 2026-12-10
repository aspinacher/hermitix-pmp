package cn.hermitix.pmp;

import cn.hermitix.pmp.testing.CaseService;
import cn.hermitix.pmp.testing.CaseService.CaseStatus;
import cn.hermitix.pmp.testing.CaseService.CaseStep;
import cn.hermitix.pmp.testing.CaseService.CaseVersion;
import cn.hermitix.pmp.testing.CaseService.ExecutionRecord;
import cn.hermitix.pmp.testing.CaseService.ExecutionVerdict;
import cn.hermitix.pmp.testing.CaseService.RejectedException;
import cn.hermitix.pmp.testing.CaseService.Repository;
import cn.hermitix.pmp.testing.CaseService.TestCase;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
import org.springframework.web.bind.annotation.RestController;

/**
 * 功能用例 API（QA-01 切片；契约与原型 m10-01/04 对齐）。
 *
 * <ul>
 *   <li>GET  /api/v1/testing/cases —— 用例列表；POST 同路径登记；</li>
 *   <li>POST /api/v1/testing/cases/{code}/versions —— 建新版本；</li>
 *   <li>GET  /api/v1/testing/cases/{code}/versions —— 版本链（可回溯）；</li>
 *   <li>GET  /api/v1/testing/cases/{code}/versions/{from}/diff/{to} —— 版本差异；</li>
 *   <li>POST /api/v1/testing/cases/{code}/versions/{v}/restore —— 版本恢复（留痕）；</li>
 *   <li>POST /api/v1/testing/cases/{code}/executions —— 执行回执（锚定版本）；</li>
 *   <li>GET  /api/v1/testing/cases/{code}/executions —— 执行记录反查；</li>
 *   <li>POST /api/v1/testing/cases/{code}/deletion —— 删除（被引用禁删）。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/testing")
public class CaseController {
    private final InMemoryCaseRepository memoryRepository = new InMemoryCaseRepository();
    private final CaseService.Repository repository;
    private final CaseService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧：无权限一律拒绝）。 */
    private final AccessController accessController;

    public CaseController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<CaseService.Repository> jpaRepo) {
        this.authController = authController;
        this.accessController = accessController;
        CaseService.Repository jpa = jpaRepo.getIfAvailable();
        this.repository = jpa != null ? jpa : memoryRepository;
        this.service = new CaseService(this.repository);
        if (jpa == null) {
            this.memoryRepository.seedDemo();
        }
    }

    InMemoryCaseRepository caseRepository() {
        return memoryRepository;
    }

    /**
     * 功能权限判定（FR-M02 接口侧：路由／按钮／接口／导出四方拒绝的统一依据）。
     *
     * <p>口径：用例域是**全局数据域**（TestCase 无项目维度），故判定走全局视图——
     * 项目级角色需带项目上下文才生效（此处无上下文，故项目级角色不授权本域）。
     * 无权限统一 403＋统一文案（与 M02 授权端点同款，禁区分「权限点不存在」与「无授权」）。
     */
    private ResponseEntity<?> forbiddenIfNoPermission(String user, String permissionCode) {
        if (accessController.decide(user, permissionCode).allowed()) {
            return null;
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Map.of("message", "无权限执行该操作"));
    }
    /**
     * 项目视图判定重载（FR-M02：项目空间 L1 数据按 projectCode 判定；null code 时仅失败关闭全局角色）。
     */
    private ResponseEntity<?> forbiddenIfNoPermission(String user, String permissionCode, String projectCode) {
        if (accessController.decide(user, permissionCode, projectCode).allowed()) {
            return null;
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Map.of("message", "无权限执行该操作"));
    }

static final class InMemoryCaseRepository implements Repository {
        private final Map<String, TestCase> cases = new LinkedHashMap<>();
        private final Map<String, List<CaseVersion>> versions = new LinkedHashMap<>();
        private final Map<String, List<ExecutionRecord>> executions = new LinkedHashMap<>();

        @Override
        public List<TestCase> cases() {
            return List.copyOf(cases.values());
        }

        @Override
        public Optional<TestCase> findCase(String code) {
            return Optional.ofNullable(cases.get(code));
        }

        @Override
        public void putCase(TestCase testCase) {
            cases.put(testCase.code(), testCase);
        }

        @Override
        public List<CaseVersion> versions(String caseCode) {
            return List.copyOf(versions.getOrDefault(caseCode, List.of()));
        }

        @Override
        public void putVersion(CaseVersion version) {
            List<CaseVersion> list = versions.computeIfAbsent(version.caseCode(),
                    k -> new ArrayList<>());
            list.removeIf(v -> v.version() == version.version());
            list.add(version);
            list.sort((a, b) -> Integer.compare(a.version(), b.version()));
        }

        @Override
        public List<ExecutionRecord> executions(String caseCode) {
            return List.copyOf(executions.getOrDefault(caseCode, List.of()));
        }

        @Override
        public void putExecution(ExecutionRecord record) {
            executions.computeIfAbsent(record.caseCode(), k -> new ArrayList<>()).add(record);
        }

        void seedDemo() {
            if (!cases.isEmpty()) {
                return;
            }
            Instant seedFrom = Instant.EPOCH;
            cases.put("CASE-01", new TestCase("CASE-01", "登录-正确口令", "M01", "PRJ-AP", 1,
                    CaseStatus.APPROVED, Set.of()));
            versions.put("CASE-01", new ArrayList<>(List.of(
                    new CaseVersion("CASE-01", 1, "初版", "zhangqm", seedFrom,
                            List.of(new CaseStep(1, "打开登录页", "显示表单"),
                                    new CaseStep(2, "输口令", "进入首页"))))));
        }
    }

    public record CreateCaseRequest(String code, String title, String module, String projectCode) {
    }

    public record StepRequest(int seq, String action, String expected) {
    }

    public record CreateVersionRequest(String note, String author,
            List<StepRequest> steps) {
    }

    public record ExecutionRequest(String id, String verdict, String executor) {
    }

    private String user(String header) {
        return authController.currentUser(header);
    }

    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", "会话无效或已过期"));
    }

    private ResponseEntity<?> conflict(RejectedException failure) {
        String message = switch (failure.reason()) {
            case REFERENCED_CASE -> "用例已被计划/执行引用，禁止删除";
            case VERSION_NOT_FOUND -> "用例版本不存在";
            case DUPLICATE -> "对象已存在";
            case NOT_FOUND -> "对象不存在";
            case ILLEGAL_TRANSITION -> "状态流转不被允许";
            case ILLEGAL_STATUS -> "状态不被允许";
            case PROJECT_REQUIRED -> "缺少项目空间归属（projectCode 必填）";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @GetMapping("/cases")
    public ResponseEntity<?> cases(@RequestHeader(value = "Authorization", required = false) String header) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 读裁剪（FR-M19＋FR-M27，G41）：全局视图有 case:read → 全量；
        // 否则按条目 projectCode 逐条判定（项目空间 L1），可见条目保留；全部不可见 → 403。
        boolean globalRead = accessController.decide(user, "case:read").allowed();
        List<Map<String, Object>> items = service.cases().stream()
                .filter(c -> globalRead
                        || accessController.decide(user, "case:read", c.projectCode()).allowed())
                .map(c -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", c.code());
            row.put("title", c.title());
            row.put("module", c.module());
            row.put("projectCode", c.projectCode());
            row.put("currentVersion", c.currentVersion());
            row.put("status", c.status().label());
            row.put("referenced", c.isReferenced());
            return row;
        }).toList();
        if (!globalRead && items.isEmpty()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "无权限执行该操作"));
        }
        if (items.isEmpty()) {  // 规则22⑨
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "用例列表为空（数据未初始化）"));
        }
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }

    @PostMapping("/cases")
    public ResponseEntity<?> create(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody CreateCaseRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：无权限统一 403
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "case:write", request.projectCode());
        if (forbidden != null) {
            return forbidden;
        }
        try {
            TestCase c = service.create(request.code(), request.title(), request.module(), request.projectCode());
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("code", c.code(), "status", c.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/cases/{code}/versions")
    public ResponseEntity<?> createVersion(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody CreateVersionRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：无权限统一 403
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "case:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            List<CaseStep> steps = request.steps() == null ? null
                    : request.steps().stream()
                            .map(s -> new CaseStep(s.seq(), s.action(), s.expected()))
                            .toList();
            CaseVersion v = service.createVersion(code, request.note(), request.author(),
                    steps);
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("case", code, "version", v.version()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/cases/{code}/versions")
    public ResponseEntity<?> versions(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：无权限统一 403
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "case:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<Map<String, Object>> items = service.versions(code).stream().map(v -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("version", v.version());
            row.put("note", v.note());
            row.put("author", v.author());
            row.put("steps", v.steps().size());
            return row;
        }).toList();
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }

    @GetMapping("/cases/{code}/versions/{from}/diff/{to}")
    public ResponseEntity<?> diff(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @PathVariable("from") int from,
            @PathVariable("to") int to) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：无权限统一 403
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "case:read");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Map<String, List<CaseStep>> d = service.diff(code, from, to);
            return ResponseEntity.ok(Map.of(
                    "added", d.getOrDefault("added", List.of()).size(),
                    "removed", d.getOrDefault("removed", List.of()).size()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/cases/{code}/versions/{v}/restore")
    public ResponseEntity<?> restore(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @PathVariable("v") int v,
            @RequestBody Map<String, String> request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：无权限统一 403
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "case:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            CaseVersion restored = service.restoreVersion(code, v,
                    request.getOrDefault("author", user));
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("case", code, "restoredVersion", restored.version()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/cases/{code}/executions")
    public ResponseEntity<?> execution(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody ExecutionRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：无权限统一 403
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "case:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            ExecutionRecord record = service.recordExecution(request.id(), code,
                    ExecutionVerdict.valueOf(request.verdict()), request.executor());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "id", record.id(), "caseVersion", record.caseVersion(),
                    "verdict", record.verdict().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/cases/{code}/executions")
    public ResponseEntity<?> executions(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：无权限统一 403
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "case:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<Map<String, Object>> items = service.executionsOf(code).stream().map(r -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", r.id());
            row.put("caseVersion", r.caseVersion());
            row.put("verdict", r.verdict().label());
            row.put("executor", r.executor());
            return row;
        }).toList();
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }

    @PostMapping("/cases/{code}/deletion")
    public ResponseEntity<?> delete(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：无权限统一 403
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "case:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            service.deleteCase(code);
            return ResponseEntity.noContent().build();
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }
}
