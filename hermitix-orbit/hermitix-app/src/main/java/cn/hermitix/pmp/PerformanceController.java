package cn.hermitix.pmp;

import cn.hermitix.pmp.testing.PerformanceService;
import cn.hermitix.pmp.testing.PerformanceService.MonitorSample;
import cn.hermitix.pmp.testing.PerformanceService.PerfReport;
import cn.hermitix.pmp.testing.PerformanceService.PerfScript;
import cn.hermitix.pmp.testing.PerformanceService.RejectedException;
import cn.hermitix.pmp.testing.PerformanceService.Repository;
import cn.hermitix.pmp.testing.PerformanceService.Scenario;
import cn.hermitix.pmp.testing.PerformanceService.ScenarioRun;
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
 * 性能场景 API（QA-06 切片；契约与 FR-M13 对齐：脚本/编排/执行/监控/报告）。
 *
 * <ul>
 *   <li>POST /api/v1/testing/perf/scripts —— 保存脚本（校验失败 409＋不生效）；</li>
 *   <li>POST /api/v1/testing/perf/scenarios —— 创建编排（未生效脚本拒）；</li>
 *   <li>POST /api/v1/testing/perf/scenarios/{code}/runs —— 触发执行（可重复）；</li>
 *   <li>POST /api/v1/testing/perf/runs/{runId}/monitors —— 监控样本（孤样本拒）；</li>
 *   <li>POST /api/v1/testing/perf/reports —— 报告（无执行记录拒）；</li>
 *   <li>GET  /api/v1/testing/perf/scenarios/{code}/runs —— 执行历史。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/testing/perf")
public class PerformanceController {
    private final InMemoryPerfRepository repository = new InMemoryPerfRepository();
    private final PerformanceService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧＋性能演练留痕）。 */
    private final AccessController accessController;

    public PerformanceController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<PerformanceService.Repository> jpaRepo) {
        this.authController = authController;
        this.accessController = accessController;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        PerformanceService.Repository jpa = jpaRepo.getIfAvailable();
        PerformanceService.Repository effective = jpa != null ? jpa : repository;
        this.service = new PerformanceService(effective);
    }

    static final class InMemoryPerfRepository implements Repository {
        private final Map<String, PerfScript> scripts = new LinkedHashMap<>();
        private final Map<String, Scenario> scenarios = new LinkedHashMap<>();
        private final Map<String, List<ScenarioRun>> runs = new LinkedHashMap<>();
        private final Map<String, List<MonitorSample>> samples = new LinkedHashMap<>();
        private final Map<String, List<PerfReport>> reports = new LinkedHashMap<>();

        @Override
        public Optional<PerfScript> findScript(String code) {
            return Optional.ofNullable(scripts.get(code));
        }

        @Override
        public void putScript(PerfScript script) {
            scripts.put(script.code(), script);
        }

        @Override
        public Optional<Scenario> findScenario(String code) {
            return Optional.ofNullable(scenarios.get(code));
        }

        @Override
        public void putScenario(Scenario scenario) {
            scenarios.put(scenario.code(), scenario);
        }

        @Override
        public List<ScenarioRun> runs(String scenarioCode) {
            return List.copyOf(runs.getOrDefault(scenarioCode, List.of()));
        }

        @Override
        public void putRun(ScenarioRun run) {
            runs.computeIfAbsent(run.scenarioCode(), k -> new java.util.ArrayList<>()).add(run);
        }

        @Override
        public List<MonitorSample> samples(String runId) {
            return List.copyOf(samples.getOrDefault(runId, List.of()));
        }

        @Override
        public void putSample(MonitorSample sample) {
            samples.computeIfAbsent(sample.runId(), k -> new java.util.ArrayList<>()).add(sample);
        }

        @Override
        public List<PerfReport> reports(String runId) {
            return List.copyOf(reports.getOrDefault(runId, List.of()));
        }

        @Override
        public void putReport(PerfReport report) {
            reports.computeIfAbsent(report.runId(), k -> new java.util.ArrayList<>()).add(report);
        }
    }

    public record SaveScriptRequest(String code, String name, String dsl, boolean valid) {
    }

    public record CreateScenarioRequest(String code, String name, String scriptCode,
            int threadCount, int durationSeconds) {
    }

    public record RunRequest(String trigger) {
    }

    public record MonitorRequest(String id, String runId, long tps, long avgResponseMs, long errorCount) {
    }

    public record ReportRequest(String code, String runId, String summary) {
    }

    private String user(String header) {
        return authController.currentUser(header);
    }

    /**
     * 功能权限判定（FR-M02 接口侧）。
     *
     * <p>口径（性能演练，FR-M13 性能）：查看演练记录需 {@code performance:read}；维护脚本/场景/发起演练/挂监控/出报告需 {@code performance:write}（写入均留痕）。无权限统一 403＋统一文案。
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
            case SCRIPT_VALIDATION_FAILED -> "DSL 校验失败，脚本未生效";
            case SCRIPT_NOT_EFFECTIVE -> "脚本未生效（校验失败），禁止编排";
            case MONITOR_ORPHAN -> "监控样本锚定的执行不存在";
            case REPORT_WITHOUT_EXECUTION -> "报告锚定的执行不存在，禁凭空生成";
            case DUPLICATE -> "对象已存在";
            case RUN_NOT_FINISHED -> "执行未结束";
            case NOT_FOUND -> "对象不存在";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @PostMapping("/scripts")
    public ResponseEntity<?> script(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody SaveScriptRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋性能演练留痕）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "performance:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            service.saveScript(request.code(), request.name(), request.dsl(), user,
                    dsl -> request.valid());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("code", request.code()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/scenarios")
    public ResponseEntity<?> scenario(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody CreateScenarioRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋性能演练留痕）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "performance:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            service.createScenario(request.code(), request.name(), request.scriptCode(),
                    request.threadCount(), request.durationSeconds());
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("code", request.code()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/scenarios/{code}/runs")
    public ResponseEntity<?> run(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody(required = false) RunRequest request) {
        if (request == null) { request = new RunRequest("anonymous"); }
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋性能演练留痕）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "performance:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            ScenarioRun run = service.run(code, request.trigger());
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("id", run.id(), "scenario", run.scenarioCode()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/scenarios/{code}/runs")
    public ResponseEntity<?> runs(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋性能演练留痕）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "performance:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<Map<String, Object>> items = service.runs(code).stream().map(r -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", r.id());
            row.put("trigger", r.trigger());
            return row;
        }).toList();
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }

    @PostMapping("/runs/monitors")
    public ResponseEntity<?> monitor(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody MonitorRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋性能演练留痕）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "performance:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            MonitorSample s = service.recordMonitor(request.id(), request.runId(), request.tps(),
                    request.avgResponseMs(), request.errorCount());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", s.id()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/reports")
    public ResponseEntity<?> report(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody ReportRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋性能演练留痕）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "performance:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            PerfReport r = service.generateReport(request.code(), request.runId(),
                    request.summary(), user);
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("code", r.code(), "runId", r.runId()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }
}
