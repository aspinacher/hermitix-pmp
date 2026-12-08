package cn.hermitix.pmp;

import cn.hermitix.pmp.testing.UiTestService;
import cn.hermitix.pmp.testing.UiTestService.RejectedException;
import cn.hermitix.pmp.testing.UiTestService.UiCaseVersion;
import cn.hermitix.pmp.testing.UiTestService.UiRun;
import cn.hermitix.pmp.testing.UiTestService.Repository;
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
 * 前端测试 API（QA-22 切片；FR-M22：用例登记/驱动执行/视觉基线比对）。
 */
@RestController
@RequestMapping("/api/v1/testing/ui")
public class UiTestController {
    private final InMemoryUiRepository repository = new InMemoryUiRepository();
    private final UiTestService service;
    private final AuthController authController;

    public UiTestController(AuthController authController,
            org.springframework.beans.factory.ObjectProvider<UiTestService.Repository> jpaRepo) {
        this.authController = authController;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        UiTestService.Repository jpa = jpaRepo.getIfAvailable();
        UiTestService.Repository effective = jpa != null ? jpa : repository;
        this.service = new UiTestService(effective);
    }

    static final class InMemoryUiRepository implements Repository {
        private final Map<String, Map<Integer, UiCaseVersion>> cases = new java.util.LinkedHashMap<>();
        private final Map<String, List<UiRun>> runs = new java.util.LinkedHashMap<>();
        private final Map<String, UiTestService.VisualBaseline> baselines = new java.util.LinkedHashMap<>();

        private String baselineKey(String caseCode, String breakpoint) {
            return caseCode + "/" + breakpoint;
        }

        @Override
        public Optional<UiCaseVersion> findCase(String code, int version) {
            return Optional.ofNullable(cases.getOrDefault(code, Map.of()).get(version));
        }

        @Override
        public int latestVersion(String code) {
            return cases.getOrDefault(code, Map.of()).keySet().stream()
                    .mapToInt(Integer::intValue).max().orElse(0);
        }

        @Override
        public void putCase(UiCaseVersion uiCase) {
            cases.computeIfAbsent(uiCase.code(), k -> new java.util.LinkedHashMap<>())
                    .put(uiCase.version(), uiCase);
        }

        @Override
        public List<UiRun> runs(String caseCode) {
            return List.copyOf(runs.getOrDefault(caseCode, List.of()));
        }

        @Override
        public void putRun(UiRun run) {
            runs.computeIfAbsent(run.caseCode(), k -> new java.util.ArrayList<>()).add(run);
        }

        @Override
        public Optional<UiTestService.VisualBaseline> findBaseline(String caseCode, String breakpoint) {
            return Optional.ofNullable(baselines.get(baselineKey(caseCode, breakpoint)));
        }

        @Override
        public void putBaseline(UiTestService.VisualBaseline baseline) {
            baselines.put(baselineKey(baseline.caseCode(), baseline.breakpoint()), baseline);
        }
    }

    public record SaveCaseRequest(String code, String driver, String script) {
    }

    public record RunRequest(String id, String driver, String verdict,
            String assertionDetail) {
    }

    public record BaselineRequest(String breakpoint, String checksum) {
    }

    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", "会话无效或已过期"));
    }

    private ResponseEntity<?> conflict(UiTestService.RejectedException failure) {
        String message = switch (failure.reason()) {
            case VISUAL_MISMATCH -> failure.detail() == null ? "视觉偏差超限" : failure.detail();
            case CASE_NOT_FOUND -> "UI 用例未登记";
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
        if (request == null || request.code() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        UiCaseVersion uiCase = service.saveUiCase(request.code(), request.driver(),
                request.script(), user);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "code", uiCase.code(), "version", uiCase.version()));
    }

    @GetMapping("/{code}/versions")
    public ResponseEntity<?> version(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestParam(value = "v", required = false) Integer v) {
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        int target = v == null ? repository.latestVersion(code) : v;
        return service.uiCaseVersion(code, target)
                .map(c -> ResponseEntity.ok(Map.<String, Object>of("code", c.code(),
                        "version", c.version(), "driver", c.driver())))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of("message", "对象不存在")));
    }

    @PostMapping("/{code}/runs")
    public ResponseEntity<?> run(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody(required = false) RunRequest request) {
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        if (request == null || request.id() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            UiRun run = service.runUi(request.id(), code, request.driver(),
                    request.verdict(), request.assertionDetail());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "id", run.id(), "caseVersion", run.caseVersion(),
                    "verdict", run.verdict()));
        } catch (UiTestService.RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/{code}/visual")
    public ResponseEntity<?> visual(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody(required = false) BaselineRequest request) {
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        if (request == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            String result = service.compareVisual(code, request.breakpoint(),
                    request.checksum());
            return ResponseEntity.ok(Map.of("case", code, "breakpoint", request.breakpoint(),
                    "result", result));
        } catch (UiTestService.RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/{code}/runs")
    public ResponseEntity<?> runs(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        List<UiRun> runs = service.runs(code);
        return ResponseEntity.ok(Map.of("items", runs.size(), "total", runs.size()));
    }
}
