package cn.hermitix.pmp;

import cn.hermitix.pmp.testing.AutomationService;
import cn.hermitix.pmp.testing.AutomationService.AutoRun;
import cn.hermitix.pmp.testing.AutomationService.Repository;
import cn.hermitix.pmp.testing.AutomationService.RejectedException;
import cn.hermitix.pmp.testing.AutomationService.SpecVersion;
import cn.hermitix.pmp.testing.DefectService;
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
 * 自动化测试 API（QA-21 切片；FR-M21：规格登记/执行/flaky 隔离/趋势/转缺陷）。
 */
@RestController
@RequestMapping("/api/v1/testing/automation")
public class AutomationController {
    private final InMemoryAutomationRepository repository = new InMemoryAutomationRepository();
    private final InMemoryAutoDefects defectRepo = new InMemoryAutoDefects();
    private final AutomationService service;
    private final DefectService defectService;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧）。 */
    private final AccessController accessController;

    public AutomationController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<AutomationService.Repository> jpaRepo,
            org.springframework.beans.factory.ObjectProvider<DefectService.Repository> jpaDefect) {
        this.authController = authController;
        this.accessController = accessController;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        AutomationService.Repository jpa = jpaRepo.getIfAvailable();
        AutomationService.Repository effective = jpa != null ? jpa : repository;
        this.service = new AutomationService(effective);
        // 缺陷仓同源接线（QA-54：双消费者共享持久化仓可选）
        DefectService.Repository jpaDef = jpaDefect.getIfAvailable();
        this.defectService = new DefectService(jpaDef != null ? jpaDef : this.defectRepo);
    }

    static final class InMemoryAutomationRepository implements Repository {
        private final Map<String, Map<Integer, SpecVersion>> specs = new java.util.LinkedHashMap<>();
        private final Map<String, List<AutoRun>> runs = new java.util.LinkedHashMap<>();
        private final java.util.Set<String> flaky = new java.util.HashSet<>();
        private final Map<String, String> flakyNotes = new java.util.LinkedHashMap<>();

        @Override
        public Optional<SpecVersion> findSpec(String code, int version) {
            return Optional.ofNullable(specs.getOrDefault(code, Map.of()).get(version));
        }

        @Override
        public int latestVersion(String code) {
            return specs.getOrDefault(code, Map.of()).keySet().stream()
                    .mapToInt(Integer::intValue).max().orElse(0);
        }

        @Override
        public void putSpec(SpecVersion spec) {
            specs.computeIfAbsent(spec.code(), k -> new java.util.LinkedHashMap<>())
                    .put(spec.version(), spec);
        }

        @Override
        public List<AutoRun> runs(String specCode) {
            return List.copyOf(runs.getOrDefault(specCode, List.of()));
        }

        @Override
        public void putRun(AutoRun run) {
            runs.computeIfAbsent(run.specCode(), k -> new java.util.ArrayList<>()).add(run);
        }

        @Override
        public boolean flakyMarked(String specCode) {
            return flaky.contains(specCode);
        }

        @Override
        public void markFlaky(String specCode, String note) {
            flaky.add(specCode);
            flakyNotes.put(specCode, note);
        }
    }

    static final class InMemoryAutoDefects implements DefectService.Repository {
        private final Map<String, DefectService.Defect> data = new java.util.LinkedHashMap<>();
        private final List<DefectService.Evidence> evidences = new java.util.ArrayList<>();

        @Override
        public Optional<DefectService.Defect> find(String code) {
            return Optional.ofNullable(data.get(code));
        }

        @Override
        public void put(DefectService.Defect defect) {
            data.put(defect.code(), defect);
        }

        @Override
        public List<DefectService.Defect> defects() {
            return List.copyOf(data.values());
        }

        @Override
        public void putEvidence(DefectService.Evidence evidence) {
            evidences.add(evidence);
        }

        @Override
        public List<DefectService.Evidence> evidences(String defectCode) {
            return evidences.stream().filter(e -> e.defectCode().equals(defectCode)).toList();
        }
    }

    public record SaveSpecRequest(String code, String framework, String script, String projectCode) {
    }

    public record RunRequest(String id, String specCode, String trigger, String verdict,
            String retryPolicy, Integer attempt) {
    }

    public record ToDefectRequest(String defectCode, String specCode, String title, String projectCode) {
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
     * <p>FR-M02 接口侧＋自动化专项：查看脚本版本与执行记录需 automation:read；维护脚本/执行/转缺陷需 automation:write（写入均留痕）。无权限统一 403＋统一文案。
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

    private ResponseEntity<?> conflict(Exception failure) {
        String message = failure instanceof AutomationService.RejectedException a
                ? switch (a.reason()) {
                    case SPEC_NOT_FOUND -> "规格未登记，禁止执行";
                    case DEFECT_SOURCE_MISSING -> "来源规格缺失，禁转缺陷";
                    case DUPLICATE -> "对象已存在";
                    case NOT_FOUND -> "对象不存在";
                    case PROJECT_REQUIRED -> "缺少项目空间归属（projectCode 必填）";
                }
                : "对象不存在";
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @PostMapping("/specs")
    public ResponseEntity<?> saveSpec(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) SaveSpecRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋自动化专项：查看脚本版本与执行记录需 automation:read；维护脚本/执行/转缺陷需 automation:write（写入均留痕）。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "automation:write", request == null ? null : request.projectCode());
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.code() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
        SpecVersion spec = service.saveSpec(request.code(), request.framework(),
                request.script(), request.projectCode(), user);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "code", spec.code(), "version", spec.version()));
        } catch (AutomationService.RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/specs/{code}/versions")
    public ResponseEntity<?> versions(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestParam(value = "version", required = false) Integer version) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋自动化专项：查看脚本版本与执行记录需 automation:read；维护脚本/执行/转缺陷需 automation:write（写入均留痕）。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "automation:read");
        if (forbidden != null) {
            return forbidden;
        }
        int target = version == null ? repository.latestVersion(code) : version;
        return service.specVersion(code, target)
                .map(spec -> ResponseEntity.ok(Map.of("code", spec.code(),
                        "version", spec.version(), "framework", spec.framework())))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of("message", "对象不存在")));
    }

    @PostMapping("/runs")
    public ResponseEntity<?> run(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) RunRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋自动化专项：查看脚本版本与执行记录需 automation:read；维护脚本/执行/转缺陷需 automation:write（写入均留痕）。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "automation:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.id() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            AutoRun run = service.run(request.id(), request.specCode(),
                    request.trigger(), request.verdict(),
                    request.retryPolicy() == null ? "" : request.retryPolicy(),
                    request.attempt() == null ? 1 : request.attempt());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "id", run.id(), "specVersion", run.specVersion(),
                    "verdict", run.verdict(), "flakyNote", run.flakyNote() == null ? "" : run.flakyNote()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/to-defect")
    public ResponseEntity<?> toDefect(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) ToDefectRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋自动化专项：查看脚本版本与执行记录需 automation:read；维护脚本/执行/转缺陷需 automation:write（写入均留痕）。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "automation:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.defectCode() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            DefectService.Defect defect = service.toDefect(defectService,
                    request.defectCode(), request.specCode(), request.title(), request.projectCode(), user);
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "code", defect.code(), "sourceCase", defect.sourceCase()));
        } catch (Exception failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/specs/{code}/runs")
    public ResponseEntity<?> runs(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋自动化专项：查看脚本版本与执行记录需 automation:read；维护脚本/执行/转缺陷需 automation:write（写入均留痕）。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "automation:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<Map<String, Object>> rows = service.runs(code).stream().map(r -> {
            Map<String, Object> row = new java.util.LinkedHashMap<>();
            row.put("id", r.id());
            row.put("specCode", r.specCode());
            row.put("specVersion", r.specVersion());
            row.put("trigger", r.trigger());
            row.put("verdict", r.verdict() == null ? "" : r.verdict());
            row.put("attempt", r.attempt());
            return row;
        }).toList();
        // 空态语义：运行时 API 空列表＝正常业务态（200＋空）。
        return ResponseEntity.ok(Map.of("items", rows, "total", rows.size()));
    }
}
