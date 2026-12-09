package cn.hermitix.pmp;

import cn.hermitix.pmp.mgmt.ReviewService;
import cn.hermitix.pmp.mgmt.ReviewService.Comment;
import cn.hermitix.pmp.mgmt.ReviewService.CommentPort;
import cn.hermitix.pmp.mgmt.ReviewService.RejectedException;
import cn.hermitix.pmp.mgmt.ReviewService.Review;
import cn.hermitix.pmp.mgmt.ReviewService.ReviewKind;
import cn.hermitix.pmp.mgmt.ReviewService.ReviewPort;
import cn.hermitix.pmp.mgmt.ReviewService.ReviewStatus;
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
 * 设计评审 API（MGMT-04 切片；契约与原型 m06-07/09 对齐）。
 *
 * <ul>
 *   <li>GET  /api/v1/mgmt/reviews —— 评审单列表；</li>
 *   <li>POST /api/v1/mgmt/reviews —— 发起评审；</li>
 *   <li>POST /api/v1/mgmt/reviews/{code}/transitions —— 流转；</li>
 *   <li>POST /api/v1/mgmt/reviews/{code}/rejection —— 驳回（无未解决意见→409 拦截）；</li>
 *   <li>POST /api/v1/mgmt/reviews/{code}/approval —— 通过（有未解决意见→409 拦截）；</li>
 *   <li>GET  /api/v1/mgmt/reviews/{code}/comments —— 意见列表；
 *       POST 同路径追加；POST /comments/{id}/resolve 标记。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/mgmt")
public class ReviewController {
    private final InMemoryReviews memoryReviews = new InMemoryReviews();
    private final InMemoryComments memoryComments = new InMemoryComments();
    private final ReviewService.ReviewPort reviewPort;
    private final ReviewService.CommentPort commentPort;
    private final ReviewService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧＋关键状态变更权限）。 */
    private final AccessController accessController;

    public ReviewController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<ReviewService.ReviewPort> jpaReview,
            org.springframework.beans.factory.ObjectProvider<ReviewService.CommentPort> jpaComment) {
        this.authController = authController;
        this.accessController = accessController;
        ReviewService.ReviewPort jr = jpaReview.getIfAvailable();
        ReviewService.CommentPort jc = jpaComment.getIfAvailable();
        this.reviewPort = jr != null ? jr : memoryReviews;
        this.commentPort = jc != null ? jc : memoryComments;
        this.service = new ReviewService(this.reviewPort, this.commentPort);
        if (jr == null) {
            this.memoryReviews.seedDemo();
        }
    }

    static final class InMemoryReviews implements ReviewPort {
        private final Map<String, Review> data = new LinkedHashMap<>();

        @Override
        public List<Review> reviews() {
            return List.copyOf(data.values());
        }

        @Override
        public Optional<Review> findReview(String code) {
            return Optional.ofNullable(data.get(code));
        }

        @Override
        public void putReview(Review review) {
            data.put(review.code(), review);
        }

        void seedDemo() {
            if (!data.isEmpty()) {
                return;
            }
            Instant seedFrom = Instant.EPOCH;
            data.put("RV-1", new Review("RV-1", "DSN-M06-01", ReviewKind.DESIGN,
                    "zhangqm", ReviewStatus.IN_REVIEW, seedFrom, null));
            data.put("RV-2", new Review("RV-2", "DSN-M06-02", ReviewKind.TECH,
                    "lisi", ReviewStatus.OPEN, seedFrom, null));
        }
    }

    static final class InMemoryComments implements CommentPort {
        private final List<Comment> data = new ArrayList<>();

        @Override
        public List<Comment> comments(String reviewCode) {
            if (reviewCode == null || reviewCode.isEmpty()) {
                return List.copyOf(data);
            }
            return data.stream().filter(c -> c.reviewCode().equals(reviewCode)).toList();
        }

        @Override
        public void putComment(Comment comment) {
            data.removeIf(c -> c.id().equals(comment.id()));
            data.add(comment);
        }
    }

    public record OpenReviewRequest(String code, String targetCode, String kind) {
    }

    public record TransitionRequest(String target) {
    }

    public record CommentRequest(String id, String author, String content) {
    }

    public record ResolveRequest(boolean resolved) {
    }

    private String user(String header) {
        return authController.currentUser(header);
    }

    /**
     * 功能权限判定（FR-M02 接口侧）。
     *
     * <p>口径（需求文档「管理闭环…关键状态变更有权限与留痕」）：查看评审单与意见需 {@code review:read}；
     * 发起评审／状态流转／登记意见／解决意见需 {@code review:write}；**评审通过或驳回需
     * {@code review:decide}**（关键状态变更独立授权）。无权限统一 403＋统一文案。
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
            case ILLEGAL_TRANSITION -> "状态流转不被允许";
            case REJECT_REQUIRES_OPEN_COMMENT -> "驳回必须挂未解决意见";
            case PASS_REQUIRES_NO_OPEN_COMMENT -> "存在未解决意见，禁止通过";
            case DUPLICATE -> "评审单已存在";
            case NOT_FOUND -> "对象不存在";
        };
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", message));
    }

    @GetMapping("/reviews")
    public ResponseEntity<?> reviews(@RequestHeader(value = "Authorization", required = false) String header) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋关键状态变更权限）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "review:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<Map<String, Object>> items = service.reviews().stream().map(r -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", r.code());
            row.put("targetCode", r.targetCode());
            row.put("kind", r.kind().label());
            row.put("owner", r.owner());
            row.put("status", r.status().label());
            return row;
        }).toList();
        if (items.isEmpty()) {  // 规则22⑨
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("message", "评审单列表为空（数据未初始化）"));
        }
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }

    @PostMapping("/reviews")
    public ResponseEntity<?> open(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody OpenReviewRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋关键状态变更权限）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "review:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Review r = service.open(request.code(), request.targetCode(),
                    ReviewKind.valueOf(request.kind()), user);
            return ResponseEntity.status(HttpStatus.CREATED)
                    .body(Map.of("code", r.code(), "status", r.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/reviews/{code}/transitions")
    public ResponseEntity<?> transition(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody TransitionRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋关键状态变更权限）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "review:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Review r = service.transition(code, ReviewStatus.valueOf(request.target()));
            return ResponseEntity.ok(Map.of("code", r.code(), "status", r.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/reviews/{code}/rejection")
    public ResponseEntity<?> reject(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋关键状态变更权限）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "review:decide");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Review r = service.reject(code);
            return ResponseEntity.ok(Map.of("code", r.code(), "status", r.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/reviews/{code}/approval")
    public ResponseEntity<?> pass(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋关键状态变更权限）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "review:decide");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Review r = service.pass(code);
            return ResponseEntity.ok(Map.of("code", r.code(), "status", r.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/reviews/{code}/comments")
    public ResponseEntity<?> comments(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋关键状态变更权限）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "review:read");
        if (forbidden != null) {
            return forbidden;
        }
        List<Map<String, Object>> items = service.comments(code).stream().map(c -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", c.id());
            row.put("author", c.author());
            row.put("content", c.content());
            row.put("resolved", c.resolved());
            return row;
        }).toList();
        return ResponseEntity.ok(Map.of("items", items, "total", items.size()));
    }

    @PostMapping("/reviews/{code}/comments")
    public ResponseEntity<?> addComment(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody CommentRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋关键状态变更权限）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "review:write");
        if (forbidden != null) {
            return forbidden;
        }
        Comment c = service.addComment(request.id(), code, request.author(),
                request.content());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Map.of("id", c.id(), "resolved", c.resolved()));
    }

    @PostMapping("/reviews/comments/{id}/resolve")
    public ResponseEntity<?> resolve(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("id") String id, @RequestBody ResolveRequest request) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋关键状态变更权限）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "review:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Comment c = service.resolveComment(id, request.resolved());
            return ResponseEntity.ok(Map.of("id", c.id(), "resolved", c.resolved()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }
}
