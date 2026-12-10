package cn.hermitix.pmp;

import cn.hermitix.pmp.mgmt.TraceabilityService;
import cn.hermitix.pmp.mgmt.TraceabilityService.Repository;
import cn.hermitix.pmp.mgmt.TraceabilityService.ReviewComment;
import cn.hermitix.pmp.mgmt.TraceabilityService.SnapshotDiff;
import cn.hermitix.pmp.mgmt.TraceabilityService.TraceRow;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.BaselineSnapshot;
import cn.hermitix.pmp.mgmt.RequirementBaselineService.Requirement;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 变更影响与追溯 API（MGMT-02 切片；契约与 FR-M06「差异比较」＋m06-09 评审意见对齐）。
 *
 * <ul>
 *   <li>GET /api/v1/mgmt/trace/matrix —— 追溯矩阵（自证一致透出）；</li>
 *   <li>GET /api/v1/mgmt/trace/baselines/{from}/diff/{to} —— 快照差异；</li>
 *   <li>GET /api/v1/mgmt/trace/requirements/{code}/impact —— 变更影响面；</li>
 *   <li>GET /api/v1/mgmt/trace/comments —— 评审意见列表；
 *       POST /api/v1/mgmt/trace/comments —— 提交意见；
 *       POST /api/v1/mgmt/trace/comments/{id}/resolve —— resolved 标记。</li>
 * </ul>
 *
 * <p>反例口径：差异的快照不存在 404 同款（禁拿空集冒充无差异）；
 * 无会话 401；意见只增不删（无删改端口）。
 */
@RestController
@RequestMapping("/api/v1/mgmt/trace")
public class TraceController {
    private final InMemoryTraceRepository repository = new InMemoryTraceRepository();
    private final TraceabilityService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧＋FR-M19「无权限内容不出现在结果与计数中」）。 */
    private final AccessController accessController;

    private final cn.hermitix.pmp.mgmt.TraceQueryService queryService;

    public TraceController(AuthController authController, AccessController accessController,
            CaseController caseController,
            MgmtController mgmtController,
            org.springframework.beans.factory.ObjectProvider<TraceabilityService.Repository> jpaRepo) {
        this.authController = authController;
        this.accessController = accessController;
        // FR-M19 全局追溯（只读消费 QA 用例仓——与页面/导出同源）
        this.queryService = new cn.hermitix.pmp.mgmt.TraceQueryService(
                () -> java.util.List.copyOf(mgmtController.mgmtRepository().requirements()),
                () -> java.util.List.copyOf(caseController.caseRepository().cases()));
        // Q1 模式：jpa 开关注入持久化仓（基线面委托同源），缺省 memory（fallback 自持内存仓＋种子）
        TraceabilityService.Repository jpa = jpaRepo.getIfAvailable();
        if (jpa != null) {
            this.service = new TraceabilityService(jpa);
        } else {
            this.service = new TraceabilityService(repository);
            this.repository.seedDemo();
        }
    }

    /** 内存仓库＋演示种子（与 MgmtController 同源演示数据；持久化按 Q1 排期）。 */
    static final class InMemoryTraceRepository implements Repository {
        private final Map<String, Requirement> reqs = new LinkedHashMap<>();
        private final Map<String, BaselineSnapshot> baselines = new LinkedHashMap<>();
        private final List<ReviewComment> comments = new ArrayList<>();

        @Override
        public List<Requirement> requirements() {
            return List.copyOf(reqs.values());
        }

        @Override
        public Optional<BaselineSnapshot> findBaseline(String code) {
            return Optional.ofNullable(baselines.get(code));
        }

        @Override
        public List<BaselineSnapshot> baselines() {
            return List.copyOf(baselines.values());
        }

        @Override
        public List<ReviewComment> comments() {
            return List.copyOf(comments);
        }

        @Override
        public void putComment(ReviewComment comment) {
            comments.removeIf(c -> c.id().equals(comment.id()));
            comments.add(comment);
        }

        /** 幂等种子（空库时；与 MgmtController 种子同口径 EPOCH 自始有效）。 */
        void seedDemo() {
            if (!reqs.isEmpty()) {
                return;
            }
            Instant seedFrom = Instant.EPOCH;
            reqs.put("FR-M06", new Requirement("FR-M06", "需求与设计",
                    cn.hermitix.pmp.mgmt.RequirementBaselineService.RequirementLevel.P1,
                    cn.hermitix.pmp.mgmt.RequirementBaselineService.RequirementStatus.BASELINED,
                    "zhangqm", seedFrom, java.util.Set.of("CASE-01")));
            baselines.put("BL-REQ-1", BaselineSnapshot.build("BL-REQ-1", "REQ", 1, null, seedFrom,
                    "zhangqm", List.of("FR-M06")));
        }
    }


    public record CommentRequest(String id, String targetCode, String targetKind,
            String author, String content) {
    }

    public record ResolveRequest(boolean resolved) {
    }

    private String user(String header) {
        return authController.currentUser(header);
    }

    /**
     * 功能权限判定（FR-M02 接口侧）。
     *
     * <p>口径（FR-M19 检索与追溯）：查看追溯矩阵／差异／影响面／意见／断链／检索／矩阵导出需
     * {@code trace:read}；登记与解决追溯意见需 {@code trace:write}。无权限统一 403＋统一文案。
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

    private ResponseEntity<?> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(Map.of("message", "会话无效或已过期"));
    }

    @GetMapping("/matrix")
    public ResponseEntity<?> matrix(@RequestHeader(value = "Authorization", required = false) String header) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M19「无权限内容不出现在结果与计数中」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "trace:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<Map<String, Object>> items = service.matrix().stream().map(r -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("requirement", r.requirementCode());
            row.put("referencedBy", List.copyOf(r.referencedBy()));
            row.put("baselines", List.copyOf(r.baselineCodes()));
            return row;
        }).toList();
        // 规则22⑨：结果集空即 FAIL——矩阵空＝拆分级联失效，判失效不判通过
        if (items.isEmpty()) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "追溯矩阵为空（数据未初始化）"));
        }
        return ResponseEntity.ok(Map.of("items", items, "consistent", service.consistent()));
    }

    @GetMapping("/baselines/{from}/diff/{to}")
    public ResponseEntity<?> diff(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("from") String from, @PathVariable("to") String to) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M19「无权限内容不出现在结果与计数中」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "trace:read");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            SnapshotDiff d = service.diff(from, to);
            return ResponseEntity.ok(Map.of(
                    "from", d.fromCode(), "to", d.toCode(),
                    "added", d.added(), "removed", d.removed(), "modified", d.modified()));
        } catch (cn.hermitix.pmp.mgmt.RequirementBaselineService.RejectedException failure) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "基线快照不存在"));
        }
    }

    @GetMapping("/requirements/{code}/impact")
    public ResponseEntity<?> impact(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M19「无权限内容不出现在结果与计数中」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "trace:read");
        if (forbidden != null) {
            return forbidden;
        }
        return ResponseEntity.ok(Map.of("requirement", code,
                "impacted", List.copyOf(service.impactOf(code))));
    }

    @GetMapping("/comments")
    public ResponseEntity<?> comments(@RequestHeader(value = "Authorization", required = false) String header) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M19「无权限内容不出现在结果与计数中」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "trace:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<Map<String, Object>> items = service.comments().stream().map(c -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", c.id());
            row.put("targetCode", c.targetCode());
            row.put("author", c.author());
            row.put("content", c.content());
            row.put("resolved", c.resolved());
            return row;
        }).toList();
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }

    @PostMapping("/comments")
    public ResponseEntity<?> addComment(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody CommentRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M19「无权限内容不出现在结果与计数中」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "trace:write");
        if (forbidden != null) {
            return forbidden;
        }
        ReviewComment c = service.addComment(request.id(), request.targetCode(),
                request.targetKind(), request.author(), request.content());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Map.of("id", c.id(), "resolved", c.resolved()));
    }

    @PostMapping("/comments/{id}/resolve")
    public ResponseEntity<?> resolve(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("id") String id, @RequestBody ResolveRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M19「无权限内容不出现在结果与计数中」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "trace:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            ReviewComment c = service.resolveComment(id, request.resolved());
            return ResponseEntity.ok(Map.of("id", c.id(), "resolved", c.resolved()));
        } catch (cn.hermitix.pmp.mgmt.RequirementBaselineService.RejectedException failure) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("message", "意见不存在"));
        }
    }

    /**
     * FR-M19：断链检测（双向一致对账的缺口清单；显式暴露禁静默补齐）。
     */
    @GetMapping("/broken-links")
    public ResponseEntity<?> brokenLinks(@RequestHeader(value = "Authorization", required = false) String header) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M19「无权限内容不出现在结果与计数中」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "trace:read");
        if (forbidden != null) {
            return forbidden;
        }
        var links = queryService.brokenLinks();
        List<Map<String, Object>> items = links.stream().map(l -> {
            Map<String, Object> row = new java.util.LinkedHashMap<>();
            row.put("source", l.sourceCode());
            row.put("kind", l.sourceKind());
            row.put("target", l.targetCode());
            row.put("reason", l.reason());
            return row;
        }).toList();
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }

    /**
     * FR-M19：关键词检索（命中回带来源域＋对象编号——可定位原文）。
     */
    @GetMapping("/search")
    public ResponseEntity<?> search(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestParam("q") String q) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M19「无权限内容不出现在结果与计数中」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "trace:read");
        if (forbidden != null) {
            return forbidden;
        }
        var hits = queryService.search(q);
        List<Map<String, Object>> items = hits.stream().map(h -> {
            Map<String, Object> row = new java.util.LinkedHashMap<>();
            row.put("domain", h.domain());
            row.put("code", h.code());
            row.put("title", h.title());
            row.put("snippet", h.snippet());
            return row;
        }).toList();
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }

    /**
     * FR-M19：矩阵导出（CSV——与页面同源：同一 queryService 实例同一算法输出，
     * 页面看到的即导出内容，禁两套实现漂移）。
     */
    @GetMapping("/matrix/export")
    public ResponseEntity<String> exportMatrix(@RequestHeader(value = "Authorization", required = false) String header) {
        String user = authController.currentUser(header);
        if (user == null) {
            return ResponseEntity.status(401).body("会话无效或已过期");
        }
        // 导出亦须拒绝（FR-M02「路由、按钮、接口和导出均拒绝」）；本端点返回纯文本 CSV，
        // 故拒绝体用纯文本（禁混用 JSON 体）。
        if (!accessController.decide(user, "trace:read").allowed()) {
            return forbiddenText();
        }
        StringBuilder csv = new StringBuilder("requirement,cases,brokenRefs\n");
        for (cn.hermitix.pmp.mgmt.TraceQueryService.TraceRow row : queryService.matrix()) {
            csv.append(row.requirementCode()).append(',')
                    .append('"').append(String.join(" ", row.coveredByCases())).append('"')
                    .append(',')
                    .append('"').append(String.join(" ", row.brokenRefs())).append('"')
                    .append('\n');
        }
        return ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=trace-matrix.csv")
                .body(csv.toString());
    }
}
