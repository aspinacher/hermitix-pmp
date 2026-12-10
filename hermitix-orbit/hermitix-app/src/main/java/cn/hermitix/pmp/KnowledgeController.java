package cn.hermitix.pmp;

import cn.hermitix.pmp.mgmt.KnowledgeService;
import cn.hermitix.pmp.mgmt.KnowledgeService.DocNode;
import cn.hermitix.pmp.mgmt.KnowledgeService.KnowledgeItem;
import cn.hermitix.pmp.mgmt.KnowledgeService.RejectedException;
import cn.hermitix.pmp.mgmt.KnowledgeService.Repository;
import cn.hermitix.pmp.mgmt.KnowledgeService.ShareRef;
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
 * 知识经验 API（QA-16 切片；FR-M25：文档树/知识条目/报告汇聚/分享引用）。
 */
@RestController
@RequestMapping("/api/v1/mgmt/knowledge")
public class KnowledgeController {
    private final InMemoryKnowledgeRepository repository = new InMemoryKnowledgeRepository();
    private final KnowledgeService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧＋FR-M25「无权限不可检索」）。 */
    private final AccessController accessController;

    public KnowledgeController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<KnowledgeService.Repository> jpaRepo) {
        this.authController = authController;
        this.accessController = accessController;
        // Q1 模式：jpa 开关注入持久化仓，缺省 memory（fallback 自持内存仓）
        KnowledgeService.Repository jpa = jpaRepo.getIfAvailable();
        KnowledgeService.Repository effective = jpa != null ? jpa : repository;
        this.service = new KnowledgeService(effective);
    }

    static final class InMemoryKnowledgeRepository implements Repository {
        private final Map<String, DocNode> docs = new java.util.LinkedHashMap<>();
        private final Map<String, KnowledgeItem> knowledge = new java.util.LinkedHashMap<>();
        private final Map<String, KnowledgeService.ReportItem> reports = new java.util.LinkedHashMap<>();
        private final Map<String, ShareRef> shares = new java.util.LinkedHashMap<>();

        @Override
        public Optional<DocNode> findDoc(String code) {
            return Optional.ofNullable(docs.get(code));
        }

        @Override
        public void putDoc(DocNode node) {
            docs.put(node.code(), node);
        }

        @Override
        public List<DocNode> docs() {
            return List.copyOf(docs.values());
        }

        @Override
        public Optional<KnowledgeItem> findKnowledge(String code) {
            return Optional.ofNullable(knowledge.get(code));
        }

        @Override
        public void putKnowledge(KnowledgeItem item) {
            knowledge.put(item.code(), item);
        }

        @Override
        public Optional<KnowledgeService.ReportItem> findReport(String reportId) {
            return Optional.ofNullable(reports.get(reportId));
        }

        @Override
        public void putReport(KnowledgeService.ReportItem report) {
            reports.put(report.reportId(), report);
        }

        @Override
        public Optional<ShareRef> findShare(String shareId) {
            return Optional.ofNullable(shares.get(shareId));
        }

        @Override
        public void putShare(ShareRef share) {
            shares.put(share.shareId(), share);
        }
    }

    public record CreateDocRequest(String code, String title, String parentCode) {
    }

    public record KnowledgeRequest(String code, String title, String content,
            String sourceRef) {
    }

    public record ReportRequest(String reportId, String title, String summary) {
    }

    public record ShareRequest(String targetCode) {
    }

    /**
     * 功能权限判定（FR-M02 接口侧）。
     *
     * <p>口径（FR-M25 知识与经验）：检索需 {@code knowledge:read}；沉淀（文档树／经验条目／报告汇聚）需
     * {@code knowledge:write}；**分享引用签发与解析同需 {@code knowledge:share}**（凭据式访问，与制品下载令牌同模式）。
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
            case PARENT_NOT_FOUND -> "父文档不存在";
            case SOURCE_REQUIRED -> "经验条目来源关联必填";
            case SHARE_EXPIRED -> "分享已过期";
            case SHARE_REVOKED -> "分享已撤销";
            case DUPLICATE -> "对象已存在";
            case NOT_FOUND -> "对象不存在";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @PostMapping("/docs")
    public ResponseEntity<?> createDoc(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) CreateDocRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M25「无权限不可检索」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "knowledge:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.code() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            DocNode node = service.createDoc(request.code(), request.title(),
                    request.parentCode(), user);
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("code", node.code()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/items")
    public ResponseEntity<?> addKnowledge(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) KnowledgeRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M25「无权限不可检索」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "knowledge:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.code() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            KnowledgeItem item = service.addKnowledge(request.code(), request.title(),
                    request.content(), request.sourceRef(), user);
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "code", item.code(), "sourceRef", item.sourceRef()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/reports")
    public ResponseEntity<?> ingest(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) ReportRequest request) {
        String user = authController.currentUser(header);
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M25「无权限不可检索」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "knowledge:write");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.reportId() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        KnowledgeService.ReportItem report = service.ingestReport(request.reportId(),
                request.title(), request.summary());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Map.of("reportId", report.reportId()));
    }

    @PostMapping("/shares")
    public ResponseEntity<?> share(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody(required = false) ShareRequest request) {
        String user = authController.currentUser(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M25「无权限不可检索」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "knowledge:share");
        if (forbidden != null) {
            return forbidden;
        }
        if (request == null || request.targetCode() == null) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "对象不存在"));
        }
        try {
            ShareRef share = service.createShare(request.targetCode(), user);
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("shareId", share.shareId()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/shares/{id}/resolve")
    public ResponseEntity<?> resolve(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("id") String id) {
        String user = authController.currentUser(header);
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M25「无权限不可检索」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "knowledge:share");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            ShareRef share = service.resolveShare(id);
            return ResponseEntity.ok(Map.of("shareId", share.shareId(),
                    "target", share.targetCode()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/docs")
    public ResponseEntity<?> docs(@RequestHeader(value = "Authorization", required = false) String header) {
        String user = authController.currentUser(header);
        if (authController.currentUser(header) == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M25「无权限不可检索」）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "knowledge:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<Map<String, Object>> rows = service.docs().stream().map(d -> {
            Map<String, Object> row = new java.util.LinkedHashMap<>();
            row.put("code", d.code());
            row.put("title", d.title());
            row.put("parentCode", d.parentCode() == null ? "" : d.parentCode());
            row.put("author", d.author());
            return row;
        }).toList();
        // 空态语义：运行时 API 空列表＝正常业务态（200＋空数组）；
        // 409「数据未初始化」是门禁口径误用于运行时 API（2026-12-08 治理批口径修正）。
        return ResponseEntity.ok(Map.of("items", rows, "total", rows.size()));
    }
}
