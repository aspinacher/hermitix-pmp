package cn.hermitix.pmp;

import cn.hermitix.pmp.testing.CaseService;
import cn.hermitix.pmp.testing.TestPlanService;
import cn.hermitix.pmp.testing.TestPlanService.PlanProgress;
import cn.hermitix.pmp.testing.TestPlanService.RejectedException;
import cn.hermitix.pmp.testing.TestPlanService.Repository;
import cn.hermitix.pmp.testing.TestPlanService.TestPlan;
import java.time.Instant;
import java.util.ArrayList;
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
 * 测试计划 API（QA-04 切片；契约与原型 m09-01/02 对齐）。
 *
 * <ul>
 *   <li>GET  /api/v1/testing/plans —— 计划列表；POST 同路径创建；</li>
 *   <li>POST /api/v1/testing/plans/{code}/transitions —— 流转；</li>
 *   <li>POST /api/v1/testing/plans/{code}/cases/{case} —— 挂用例；</li>
 *   <li>POST /api/v1/testing/plans/{code}/executions —— 记录执行回执；</li>
 *   <li>GET  /api/v1/testing/plans/{code}/progress —— 进度（实算）；</li>
 *   <li>POST /api/v1/testing/plans/{code}/completion —— 完成（无证据拒）。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/testing/plans")
public class TestPlanController {
    private final InMemoryPlanRepository repository = new InMemoryPlanRepository();
    private final TestPlanService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧：无权限一律拒绝）。 */
    private final AccessController accessController;

    public TestPlanController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<TestPlanService.Repository> jpaRepo) {
        this.authController = authController;
        this.accessController = accessController;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        TestPlanService.Repository jpa = jpaRepo.getIfAvailable();
        TestPlanService.Repository effective = jpa != null ? jpa : repository;
        this.service = new TestPlanService(effective);
    }

    static final class InMemoryPlanRepository implements Repository {
        private final Map<String, TestPlan> plans = new LinkedHashMap<>();
        private final Map<String, List<TestPlanService.PlanExecution>> executions = new LinkedHashMap<>();

        @Override
        public List<TestPlan> plans() {
            return List.copyOf(plans.values());
        }

        @Override
        public Optional<TestPlan> findPlan(String code) {
            return Optional.ofNullable(plans.get(code));
        }

        @Override
        public void putPlan(TestPlan plan) {
            plans.put(plan.code(), plan);
        }

        @Override
        public List<TestPlanService.PlanExecution> executions(String planCode) {
            return List.copyOf(executions.getOrDefault(planCode, List.of()));
        }

        @Override
        public void putExecution(TestPlanService.PlanExecution record) {
            executions.computeIfAbsent(record.planCode(), k -> new ArrayList<>()).add(record);
        }
    }

    public record CreatePlanRequest(String code, String name, String projectCode) {
    }

    public record TransitionRequest(String target) {
    }

    public record ExecutionRequest(String id, String caseCode, String verdict,
            String executor) {
    }

    private String user(String header) {
        return authController.currentUser(header);
    }

    /**
     * 功能权限判定（FR-M02 接口侧：路由／按钮／接口／导出四方拒绝的统一依据）。
     *
     * <p>口径：计划域数据无项目维度（TestPlan 无 projectCode）→ 判定走全局视图；
     * 项目级角色需带项目上下文才生效。无权限统一 403＋统一文案（与 M02 授权端点同款）。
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

    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", "会话无效或已过期"));
    }

    private ResponseEntity<?> conflict(RejectedException failure) {
        String message = switch (failure.reason()) {
            case ILLEGAL_TRANSITION -> "计划状态流转不被允许";
            case PLAN_NOT_ACTIVATED -> "计划未激活，禁止该操作";
            case NO_EVIDENCE_FOR_COMPLETE -> "无执行证据，不得显示已完成";
            case CASE_NOT_IN_PLAN -> "用例不在计划范围内";
            case PROJECT_REQUIRED -> "缺少项目空间归属（projectCode 必填）";
            case DUPLICATE -> "计划已存在";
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
        // 读裁剪（FR-M19＋FR-M27，G41）：全局视图有 plan:read → 全量；
        // 否则按条目 projectCode 逐条判定（项目空间 L1），可见条目保留；全部不可见 → 403。
        boolean globalRead = accessController.decide(user, "plan:read").allowed();
        List<Map<String, Object>> items = service.plans().stream()
                .filter(p -> globalRead
                        || accessController.decide(user, "plan:read", p.projectCode()).allowed())
                .map(p -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", p.code());
            row.put("name", p.name());
            row.put("owner", p.owner());
            row.put("projectCode", p.projectCode());
            row.put("status", p.status().label());
            return row;
        }).toList();
        if (!globalRead && items.isEmpty()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "无权限执行该操作"));
        }
        if (items.isEmpty()) {  // 规则22⑨
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "计划列表为空（数据未初始化）"));
        }
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody CreatePlanRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：计划域按读/写权限点约束
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "plan:write", request.projectCode());
        if (forbidden != null) {
            return forbidden;
        }
        try {
            TestPlan p = service.create(request.code(), request.name(), user, request.projectCode());
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("code", p.code(), "status", p.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/{code}/transitions")
    public ResponseEntity<?> transition(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody TransitionRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：计划域按读/写权限点约束
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "plan:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            TestPlan p = service.transition(code,
                    TestPlanService.PlanStatus.valueOf(request.target()));
            return ResponseEntity.ok(Map.of("code", p.code(), "status", p.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/{code}/cases/{caseCode}")
    public ResponseEntity<?> attach(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @PathVariable("caseCode") String caseCode) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：计划域按读/写权限点约束
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "plan:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            service.attachCase(code, caseCode);
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("plan", code, "case", caseCode));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/{code}/executions")
    public ResponseEntity<?> execution(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody ExecutionRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：计划域按读/写权限点约束
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "plan:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            TestPlanService.PlanExecution r = service.recordExecution(request.id(), code,
                    request.caseCode(), CaseService.ExecutionVerdict.valueOf(request.verdict()),
                    request.executor());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "id", r.id(), "caseCode", r.caseCode(),
                    "verdict", r.verdict().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/{code}/progress")
    public ResponseEntity<?> progress(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：计划域按读/写权限点约束
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "plan:read");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            PlanProgress p = service.progress(code);
            return ResponseEntity.ok(Map.of(
                    "totalCases", p.totalCases(),
                    "executedCases", p.executedCases(),
                    "passed", p.passed(),
                    "failed", p.failed(),
                    "allExecuted", p.allExecuted()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/{code}/completion")
    public ResponseEntity<?> complete(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：计划域按读/写权限点约束
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "plan:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            TestPlan p = service.complete(code);
            return ResponseEntity.ok(Map.of("code", p.code(), "status", p.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }
}
