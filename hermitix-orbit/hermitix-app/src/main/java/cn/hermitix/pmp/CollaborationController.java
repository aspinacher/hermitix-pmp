package cn.hermitix.pmp;

import cn.hermitix.pmp.mgmt.AuditService;
import cn.hermitix.pmp.mgmt.CollaborationService;
import cn.hermitix.pmp.mgmt.CollaborationService.BoardCard;
import cn.hermitix.pmp.mgmt.CollaborationService.RejectedException;
import cn.hermitix.pmp.mgmt.CollaborationService.Repository;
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
 * 计划与协作 API（QA-28 切片；FR-M08：迭代/看板导入/进度/工时）。
 */
@RestController
@RequestMapping("/api/v1/mgmt/collab")
public class CollaborationController {
    private final InMemoryCollabRepository repository = new InMemoryCollabRepository();
    private final InMemoryCollabAuditRepository auditRepo = new InMemoryCollabAuditRepository();
    private final CollaborationService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧：无权限一律拒绝）。 */
    private final AccessController accessController;
    /**
     * 他人工时报告可见口径（2026-12-08 治理批，**多方案并存待用户决策**）：
     *
     * <ul>
     * <li>{@code union}（默认）＝可见 ＝ 本人 ∪ 持 {@code collab:read} 权限者（主管视角）。</li>
     * <li>{@code self} ＝仅本人可见（最严；主管也看不到下属报告）。</li>
     * </ul>
     * 切换：配置 {@code hermitix.access.collab-report-visibility=union|self}。
     */
    private final String reportVisibilityMode;

    public CollaborationController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<CollaborationService.Repository> jpaRepo,
            org.springframework.beans.factory.ObjectProvider<AuditService.Repository> jpaAuditProvider,
            @org.springframework.beans.factory.annotation.Value(
                    "${hermitix.access.collab-report-visibility:union}") String reportVisibilityMode) {
        this.authController = authController;
        this.accessController = accessController;
        this.reportVisibilityMode = reportVisibilityMode == null || reportVisibilityMode.isBlank()
                ? "union" : reportVisibilityMode;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        CollaborationService.Repository jpa = jpaRepo.getIfAvailable();
        CollaborationService.Repository effective = jpa != null ? jpa : repository;
        AuditService.Repository jpaAudit = jpaAuditProvider.getIfAvailable();
        AuditService.Repository auditEffective = jpaAudit != null ? jpaAudit : auditRepo;
        this.service = new CollaborationService(effective, new AuditService(auditEffective));
    }

    static final class InMemoryCollabRepository implements Repository {
        private final Map<String, CollaborationService.Iteration> iterations = new java.util.LinkedHashMap<>();
        private final Map<String, List<BoardCard>> boards = new java.util.LinkedHashMap<>();
        private final List<CollaborationService.WorkHour> hours = new java.util.ArrayList<>();

        @Override
        public Optional<CollaborationService.Iteration> findIteration(String code) {
            return Optional.ofNullable(iterations.get(code));
        }

        @Override
        public void putIteration(CollaborationService.Iteration iteration) {
            iterations.put(iteration.code(), iteration);
        }

        @Override
        public List<CollaborationService.Iteration> iterations() {
            return List.copyOf(iterations.values());
        }

        @Override
        public void replaceBoard(String iterationCode, List<BoardCard> cards) {
            boards.put(iterationCode, List.copyOf(cards));
        }

        @Override
        public List<BoardCard> board(String iterationCode) {
            return List.copyOf(boards.getOrDefault(iterationCode, List.of()));
        }

        private final Map<String, String> minutes = new java.util.LinkedHashMap<>();

        @Override
        public void putMinutes(String meetingCode, String minutesDocCode) {
            minutes.put(meetingCode, minutesDocCode);
        }

        @Override
        public java.util.Optional<String> findMinutes(String meetingCode) {
            return java.util.Optional.ofNullable(minutes.get(meetingCode));
        }

        private final Map<String, CollaborationService.StickyNote> stickies = new java.util.LinkedHashMap<>();

        @Override
        public void putSticky(CollaborationService.StickyNote sticky) {
            stickies.put(sticky.id(), sticky);
        }

        @Override
        public Optional<CollaborationService.StickyNote> findSticky(String stickyId) {
            return java.util.Optional.ofNullable(stickies.get(stickyId));
        }

        private final List<CollaborationService.WorkReport> reportData = new java.util.ArrayList<>();

        @Override
        public void putReport(CollaborationService.WorkReport report) {
            reportData.add(report);
        }

        @Override
        public List<CollaborationService.WorkReport> reports() {
            return List.copyOf(reportData);
        }

        @Override
        public List<CollaborationService.StickyNote> stickiesByIteration(String iterationCode) {
            return stickies.values().stream()
                    .filter(s -> s.iterationCode().equals(iterationCode))
                    .sorted(java.util.Comparator.comparing(CollaborationService.StickyNote::pinned).reversed())
                    .toList();
        }

        @Override
        public void putWorkHour(CollaborationService.WorkHour hour) {
            hours.add(hour);
        }

        @Override
        public List<CollaborationService.WorkHour> workHours() {
            return List.copyOf(hours);
        }
    }

    static final class InMemoryCollabAuditRepository implements cn.hermitix.pmp.mgmt.AuditService.Repository {
        private final List<cn.hermitix.pmp.mgmt.AuditService.AuditEntry> data = new java.util.ArrayList<>();

        @Override
        public List<cn.hermitix.pmp.mgmt.AuditService.AuditEntry> entries() {
            return List.copyOf(data);
        }

        @Override
        public void put(cn.hermitix.pmp.mgmt.AuditService.AuditEntry entry) {
            data.add(entry);
        }

        @Override
        public int purgeByObject(String objectType, String objectCode) {
            return 0;
        }
    }

    public record IterationRequest(String code, String name) {
    }

    public record CardRequest(String id, String title, String column) {
    }

    public record WorkHourRequest(String id, String person, double hours) {
    }

    /**
     * 功能权限判定（FR-M02 接口侧：路由／按钮／接口／导出四方拒绝的统一依据）。
     *
     * <p>口径：协作域数据无项目维度（Iteration/StickyNote/WorkReport 均无 projectCode）→ 判定走全局视图。
     * 无权限统一 403＋统一文案（与 M02 授权端点同款）。
     */
    private ResponseEntity<?> forbiddenIfNoPermission(String user, String permissionCode) {
        if (accessController.decide(user, permissionCode).allowed()) {
            return null;
        }
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(Map.of("message", "无权限执行该操作"));
    }

    /** 导出端点的拒绝响应（该端点返回纯文本 CSV，禁混用 JSON 体）。 */
    private ResponseEntity<String> forbiddenText() {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body("无权限执行该操作");
    }

    /** 他人工时报告是否可见（多方案口径，见字段注释）。 */
    private boolean reportVisible(String user, String person) {
        if (user.equals(person)) {
            return true;
        }
        if ("self".equals(reportVisibilityMode)) {
            return false;
        }
        return accessController.decide(user, "collab:read").allowed();
    }

    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", "会话无效或已过期"));
    }

    private ResponseEntity<?> conflict(RejectedException failure) {
        String message = switch (failure.reason()) {
            case INVALID_BOARD_IMPORT -> failure.detail() == null
                    ? "非法看板导入" : failure.detail();
            case ILLEGAL_TRANSITION -> "迭代阶段流转不被允许";
            case DUPLICATE -> "迭代已存在";
            case NOT_FOUND -> "对象不存在";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @PostMapping("/iterations")
    public ResponseEntity<?> create(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) IterationRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：协作域按读/写权限点约束
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "collab:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.code() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            CollaborationService.Iteration iteration = service.createIteration(
                    request.code(), request.name());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "code", iteration.code(), "stage", iteration.stage()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/iterations/{code}/board")
    public ResponseEntity<?> importBoard(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code,
            @RequestBody(required = false) List<CardRequest> request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：协作域按读/写权限点约束
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "collab:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        List<BoardCard> cards = request.stream()
                .map(r -> new BoardCard(r.id(), code, r.column(), r.title()))
                .toList();
        try {
            int imported = service.importBoard(code, cards);
            return ResponseEntity.ok(Map.of("iteration", code, "imported", imported));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/iterations/{code}/progress")
    public ResponseEntity<?> progress(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：协作域按读/写权限点约束
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "collab:read");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            double progress = service.progress(code);
            return ResponseEntity.ok(Map.of("iteration", code, "progress", progress));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/iterations/{code}/work-hours")
    public ResponseEntity<?> logWork(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody(required = false) WorkHourRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：协作域按读/写权限点约束
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "collab:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.id() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            service.logWork(request.id(), code, request.person(), request.hours());
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "iteration", code, "person", request.person()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    /** 按会议反查纪要文档（FR-M08「会议可关联纪要」查询面）。 */
    @GetMapping("/meetings/{meetingCode}/minutes")
    public ResponseEntity<?> minutes(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("meetingCode") String meetingCode) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：协作域按读/写权限点约束
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "collab:read");
        if (forbidden != null) {
            return forbidden;
        }
        return service.minutesOf(meetingCode)
                .map(doc -> ResponseEntity.ok(Map.<String, Object>of("meeting", meetingCode,
                        "minutesDoc", doc)))
                .orElseGet(() -> ResponseEntity.status(HttpStatus.CONFLICT)
                        .body(Map.of("message", "对象不存在")));
    }

    /** 关联纪要（会议锚定纪要文档——留痕＋数据源双写）。 */
    @PostMapping("/meetings/{meetingCode}/minutes")
    public ResponseEntity<?> attach(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("meetingCode") String meetingCode,
            @RequestBody(required = false) Map<String, String> body) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：协作域按读/写权限点约束
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "collab:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (body == null || body.get("minutesDoc") == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        service.attachMinutes(meetingCode, body.get("minutesDoc"));
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "meeting", meetingCode, "minutesDoc", body.get("minutesDoc")));
    }

    /** 协作数据导出（CSV——与页面明细同源，禁两套实现漂移）。 */
    @GetMapping("/iterations/{code}/board/export")
    public ResponseEntity<String> exportBoard(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = authController.currentUser(header);
        if (user == null) {
            return ResponseEntity.status(401).body("会话无效或已过期");
        }
        // 导出亦须拒绝（FR-M02「路由、按钮、接口和导出均拒绝」）
        if (!accessController.decide(user, "collab:read").allowed()) {
            return forbiddenText();
        }
        try {
            List<String> lines = service.exportBoardCsv(code);
            return ResponseEntity.ok()
                    .header("Content-Disposition", "attachment; filename=board-" + code + ".csv")
                    .body(String.join("\n", lines));
        } catch (RejectedException failure) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body("对象不存在");
        }
    }

    /** 便签登记（内容必填；迭代必须存在）。 */
    @PostMapping("/iterations/{code}/stickies")
    public ResponseEntity<?> createSticky(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody(required = false) Map<String, String> body) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：协作域按读/写权限点约束
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "collab:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (body == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            CollaborationService.StickyNote sticky = service.createSticky(
                    body.getOrDefault("id", "S-" + System.nanoTime()), code,
                    body.get("content"), user);
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "id", sticky.id(), "pinned", sticky.pinned()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    /** 便签列表（按迭代，置顶优先）。 */
    @GetMapping("/iterations/{code}/stickies")
    public ResponseEntity<?> stickies(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：协作域按读/写权限点约束
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "collab:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<CollaborationService.StickyNote> stickies = service.stickies(code);
        return ResponseEntity.ok(Map.of("items", stickies.size(), "total", stickies.size()));
    }

    /** 便签置顶翻转。 */
    @PostMapping("/stickies/{stickyId}/pin")
    public ResponseEntity<?> pin(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("stickyId") String stickyId) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：协作域按读/写权限点约束
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "collab:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            CollaborationService.StickyNote sticky = service.togglePin(stickyId);
            return ResponseEntity.ok(Map.of("id", sticky.id(), "pinned", sticky.pinned()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    /** 工作汇报登记（内容必填；迭代必须存在）。 */
    @PostMapping("/iterations/{code}/reports")
    public ResponseEntity<?> logReport(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody(required = false) Map<String, String> body) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：协作域按读/写权限点约束
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "collab:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (body == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            CollaborationService.WorkReport report = service.logReport(
                    body.getOrDefault("id", "WR-" + System.nanoTime()), code,
                    body.getOrDefault("person", user), body.get("content"));
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "id", report.id(), "person", report.person()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    /** 工作汇报查询（按迭代）。 */
    @GetMapping("/iterations/{code}/reports")
    public ResponseEntity<?> reports(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧）：协作域按读/写权限点约束
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "collab:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<CollaborationService.WorkReport> reports = service.reports(code);
        return ResponseEntity.ok(Map.of("items", reports.size(), "total", reports.size()));
    }

    /** 工作汇报查询（按人）。 */
    @GetMapping("/reports/by-person")
    public ResponseEntity<?> reportsByPerson(@RequestHeader(value = "Authorization", required = false) String header,
            @org.springframework.web.bind.annotation.RequestParam("person") String person) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 他人工时报告可见性（多方案口径：本人 ∪ 持 collab:read 权限者 / 仅本人）
        if (!reportVisible(user, person)) {
            return forbiddenIfNoPermission(user, "collab:read");
        }
        List<CollaborationService.WorkReport> reports = service.reportsByPerson(person);
        return ResponseEntity.ok(Map.of("items", reports.size(), "total", reports.size()));
    }
}
