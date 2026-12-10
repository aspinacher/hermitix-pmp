package cn.hermitix.pmp;

import cn.hermitix.pmp.testing.DefectService;
import cn.hermitix.pmp.testing.DefectService.Defect;
import cn.hermitix.pmp.testing.DefectService.DefectStatus;
import cn.hermitix.pmp.testing.DefectService.RejectedException;
import cn.hermitix.pmp.testing.DefectService.Repository;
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
 * 缺陷 API（QA-15 切片；FR-M11：提交/流转/关闭/一键转/统计）。
 */
@RestController
@RequestMapping("/api/v1/testing/defects")
public class DefectController {
    private final InMemoryDefectRepository repository = new InMemoryDefectRepository();
    private final DefectService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧：无权限一律拒绝）。 */
    private final AccessController accessController;

    public DefectController(AuthController authController, AccessController accessController) {
        this.authController = authController;
        this.accessController = accessController;
        this.service = new DefectService(repository);
    }

    static final class InMemoryDefectRepository implements Repository {
        private final Map<String, Defect> data = new java.util.LinkedHashMap<>();
        private final List<DefectService.Evidence> evidences = new java.util.ArrayList<>();

        @Override
        public Optional<Defect> find(String code) {
            return Optional.ofNullable(data.get(code));
        }

        @Override
        public void put(Defect defect) {
            data.put(defect.code(), defect);
        }

        @Override
        public List<Defect> defects() {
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

    public record SubmitRequest(String code, String title, String severity, String projectCode) {
    }

    public record FromCaseRequest(String code, String sourceCase, String title, String projectCode,
            String severity) {
    }

    public record TransitionRequest(String target) {
    }

    public record CloseRequest(String verifyNote) {
    }

    public record EvidenceRequest(String id, String fileName, String contentRef) {
    }

    /**
     * 功能权限判定（FR-M02 接口侧：路由／按钮／接口／导出四方拒绝的统一依据）。
     *
     * <p>口径：缺陷域数据无项目维度 → 判定走全局视图（项目级角色需带项目上下文才生效）。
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


    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", "会话无效或已过期"));
    }

    private ResponseEntity<?> conflict(RejectedException failure) {
        String message = switch (failure.reason()) {
            case MISSING_REQUIRED -> "缺陷标题与严重度为必填";
            case CLOSE_REQUIRES_EVIDENCE -> "关闭必须填写验证记录";
            case PROJECT_REQUIRED -> "缺少项目空间归属（projectCode 必填）";
            case SOURCE_CASE_NOT_FOUND -> "来源用例为空，一键转缺陷须锚定来源";
            case ILLEGAL_TRANSITION -> "缺陷状态流转不被允许";
            case DUPLICATE -> "缺陷已存在";
            case NOT_FOUND -> "对象不存在";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    private Map<String, Object> row(Defect d) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("code", d.code());
        row.put("title", d.title());
        row.put("severity", d.severity());
        row.put("status", d.status().label());
        row.put("sourceCase", d.sourceCase() == null ? "" : d.sourceCase());
        return row;
    }

    @PostMapping
    public ResponseEntity<?> submit(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) SubmitRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：无权限统一 403
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "defect:write", request.projectCode());
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.code() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            Defect d = service.submit(request.code(), request.title(), request.severity(), request.projectCode(), user);
            return ResponseEntity.status(HttpStatus.CREATED).body(row(d));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/from-case")
    public ResponseEntity<?> fromCase(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) FromCaseRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：无权限统一 403
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "defect:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.code() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            Defect d = service.fromCase(request.code(), request.sourceCase(),
                    request.title(), request.severity(), request.projectCode(), user);
            return ResponseEntity.status(HttpStatus.CREATED).body(row(d));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/{code}/transitions")
    public ResponseEntity<?> transition(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody TransitionRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：无权限统一 403
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "defect:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Defect d = service.transition(code, DefectStatus.valueOf(request.target()));
            return ResponseEntity.ok(row(d));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/{code}/closure")
    public ResponseEntity<?> close(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody(required = false) CloseRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：无权限统一 403
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "defect:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Defect d = service.close(code, request == null ? null : request.verifyNote());
            return ResponseEntity.ok(row(d));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/{code}/evidences")
    public ResponseEntity<?> evidence(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody(required = false) EvidenceRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：无权限统一 403
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "defect:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.id() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            DefectService.Evidence evidence = service.attach(request.id(), code,
                    request.fileName(), request.contentRef());
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("id", evidence.id(), "defect", evidence.defectCode()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }



    @GetMapping
    public ResponseEntity<?> defects(@RequestHeader(value = "Authorization", required = false) String header) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 读裁剪（FR-M19＋FR-M27，G42）：与用例/计划列表同构口径
        boolean globalRead = accessController.decide(user, "defect:read").allowed();
        List<Map<String, Object>> items = service.defects().stream()
                .filter(d -> globalRead
                        || accessController.decide(user, "defect:read", d.projectCode()).allowed())
                .map(d -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", d.code());
            row.put("title", d.title());
            row.put("severity", d.severity());
            row.put("projectCode", d.projectCode());
            row.put("status", d.status().label());
            row.put("sourceCase", d.sourceCase());
            return row;
        }).toList();
        if (!globalRead && items.isEmpty()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("message", "无权限执行该操作"));
        }
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }
    @GetMapping("/stats")
    public ResponseEntity<?> stats(@RequestHeader(value = "Authorization", required = false) String header) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 读裁剪（FR-M19，G42）：全局读权全量聚合；项目视图有任一可见条目 → 按可见项目重算聚合（无权限内容不出现在计数中）；全不可见 → 403
        boolean globalRead = accessController.decide(user, "defect:read").allowed();
        if (!globalRead) {
            boolean anyVisible = service.defects().stream()
                    .anyMatch(d -> accessController.decide(user, "defect:read", d.projectCode()).allowed());
            if (!anyVisible) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(Map.of("message", "无权限执行该操作"));
            }
        }
        return ResponseEntity.ok(service.stats(d -> globalRead
                || accessController.decide(user, "defect:read", d.projectCode()).allowed()));
    }
}
