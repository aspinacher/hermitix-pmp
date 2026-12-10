package cn.hermitix.pmp;

import cn.hermitix.pmp.testing.ChaosService;
import cn.hermitix.pmp.testing.ChaosService.RejectedException;
import cn.hermitix.pmp.testing.ChaosService.Repository;
import cn.hermitix.pmp.testing.ChaosService.RunRecord;
import cn.hermitix.pmp.testing.ChaosService.Scenario;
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
 * 混沌工程 API（QA-24 切片；FR-M20：场景/演练/中止回滚/留痕）。
 */
@RestController
@RequestMapping("/api/v1/testing/chaos")
public class ChaosController {
    private final InMemoryChaosRepository repository = new InMemoryChaosRepository();
    private final ChaosService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧＋混沌演练高危写）。 */
    private final AccessController accessController;

    public ChaosController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<ChaosService.Repository> jpaRepo) {
        this.authController = authController;
        this.accessController = accessController;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        ChaosService.Repository jpa = jpaRepo.getIfAvailable();
        ChaosService.Repository effective = jpa != null ? jpa : repository;
        this.service = new ChaosService(effective);
    }

    static final class InMemoryChaosRepository implements Repository {
        private final Map<String, Scenario> scenarios = new java.util.LinkedHashMap<>();
        private final Map<String, List<RunRecord>> runs = new java.util.LinkedHashMap<>();

        @Override
        public Optional<Scenario> findScenario(String code) {
            return Optional.ofNullable(scenarios.get(code));
        }

        @Override
        public void putScenario(Scenario scenario) {
            scenarios.put(scenario.code(), scenario);
        }

        @Override
        public List<RunRecord> runs(String scenarioCode) {
            return List.copyOf(runs.getOrDefault(scenarioCode, List.of()));
        }

        @Override
        public void putRun(RunRecord run) {
            runs.computeIfAbsent(run.scenarioCode(), k -> new java.util.ArrayList<>()).add(run);
        }
    }

    public record ScenarioRequest(String code, String name, String faultTemplate,
            String steadyStateMetric, String hypothesis, List<String> targetNodes,
            String abortCondition) {
    }

    public record StartRequest(String runId, String injectionNode) {
    }

    public record FinishRequest(String runId, String injectionResult, String rollbackNote) {
    }

    /**
     * 功能权限判定（FR-M02 接口侧）。
     *
     * <p>口径（混沌演练，归 M17 运维值班）：查看演练记录需 {@code chaos:read}；
     * 创建场景／注入开始／完成／中止属**故障注入高危写**，需 {@code chaos:write}。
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
            case TEMPLATE_NOT_FOUND -> "不存在故障模板";
            case HYPOTHESIS_REQUIRED -> failure.detail() == null
                    ? "稳态指标与验证假设未声明，拒绝执行" : failure.detail();
            case NODE_NOT_IN_RADIUS -> failure.detail() == null
                    ? "注入节点超出爆炸半径" : failure.detail();
            case ILLEGAL_TRANSITION -> "演练状态流转不被允许";
            case DUPLICATE -> "场景已存在";
            case NOT_FOUND -> "对象不存在";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @PostMapping("/scenarios")
    public ResponseEntity<?> create(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) ScenarioRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋混沌演练高危写）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "chaos:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.code() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            Scenario scenario = service.createScenario(request.code(), request.name(),
                    request.faultTemplate(), request.steadyStateMetric(), request.hypothesis(),
                    request.targetNodes(), request.abortCondition(), user);
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "code", scenario.code(), "template", scenario.faultTemplate()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/runs")
    public ResponseEntity<?> start(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) StartRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋混沌演练高危写）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "chaos:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.runId() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            RunRecord run = service.start(request.runId(),
                    request.runId().split("/")[0], request.injectionNode());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "id", run.id(), "state", run.state()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/runs/completion")
    public ResponseEntity<?> complete(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) FinishRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋混沌演练高危写）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "chaos:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            RunRecord run = service.complete(request.runId(),
                    request == null ? "" : request.injectionResult());
            return ResponseEntity.ok(Map.of("id", run.id(), "state", run.state()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/runs/abort")
    public ResponseEntity<?> abort(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) FinishRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋混沌演练高危写）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "chaos:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            RunRecord run = service.abort(request.runId(),
                    request == null ? "" : request.rollbackNote());
            return ResponseEntity.ok(Map.of("id", run.id(), "state", run.state(),
                    "rollbackNote", run.rollbackNote() == null ? "" : run.rollbackNote()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/scenarios/{code}/runs")
    public ResponseEntity<?> runs(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋混沌演练高危写）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "chaos:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<Map<String, Object>> rows = service.runs(code).stream().map(r -> {
            Map<String, Object> row = new java.util.LinkedHashMap<>();
            row.put("id", r.id());
            row.put("scenarioCode", r.scenarioCode());
            row.put("state", r.state());
            row.put("injectionResult", r.injectionResult() == null ? "" : r.injectionResult());
            return row;
        }).toList();
        // 空态语义：运行时 API 空列表＝正常业务态（200＋空）。
        return ResponseEntity.ok(Map.of("items", rows, "total", rows.size()));
    }
}
