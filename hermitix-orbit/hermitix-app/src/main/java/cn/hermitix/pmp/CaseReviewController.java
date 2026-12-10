package cn.hermitix.pmp;

import cn.hermitix.pmp.testing.CaseReviewService;
import cn.hermitix.pmp.testing.CaseReviewService.CaseStatusPort;
import cn.hermitix.pmp.testing.CaseReviewService.ImportRow;
import cn.hermitix.pmp.testing.CaseReviewService.RejectedException;
import cn.hermitix.pmp.testing.CaseReviewService.Review;
import cn.hermitix.pmp.testing.CaseReviewService.ReviewPort;
import cn.hermitix.pmp.testing.CaseReviewService.ReviewStatus;
import cn.hermitix.pmp.testing.CaseService.CaseStatus;
import cn.hermitix.pmp.testing.CaseService.TestCase;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
 * 用例评审 API（QA-02 切片；契约与原型 m10-03/10 对齐）。
 *
 * <ul>
 *   <li>POST /api/v1/testing/cases/{code}/review-submission —— 提交评审；</li>
 *   <li>POST /api/v1/testing/cases/{code}/review-pass —— 评审通过；</li>
 *   <li>POST /api/v1/testing/cases/{code}/review-rejection —— 评审驳回（必填意见）；</li>
 *   <li>GET  /api/v1/testing/cases/{code}/review —— 评审当前态；</li>
 *   <li>POST /api/v1/testing/case-imports —— 批量导入（原子性）。</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/testing")
public class CaseReviewController {
    private final InMemoryReviewRepository reviews = new InMemoryReviewRepository();
    private final InMemoryReviewCases cases = new InMemoryReviewCases();
    private final CaseReviewService service;
    private final AuthController authController;
    /** M02 授权判定（FR-M02 接口侧）。 */
    private final AccessController accessController;

    public CaseReviewController(AuthController authController, AccessController accessController,
            org.springframework.beans.factory.ObjectProvider<CaseReviewService.ReviewPort> jpaReviews,
            org.springframework.beans.factory.ObjectProvider<CaseReviewService.CaseStatusPort> jpaCases) {
        this.authController = authController;
        this.accessController = accessController;
        // 同源复用：jpa 模式下评审侧与用例侧共用同一 JPA 适配器（TestingJpaAdapter 同时
        // 实现 ReviewPort＋CaseStatusPort）——否则评审仓与用例仓各持一份内存副本，
        // 「建用例→提交评审」跨控制器链路断裂（2026-12-08 治理批真实执行 IT 后暴露）。
        CaseReviewService.ReviewPort reviewPort = jpaReviews.getIfAvailable();
        CaseReviewService.CaseStatusPort casePort = jpaCases.getIfAvailable();
        this.service = new CaseReviewService(reviewPort != null ? reviewPort : reviews,
                casePort != null ? casePort : cases);
        if (reviewPort == null) {
            this.reviews.seedDemo();
        }
        if (casePort == null) {
            this.cases.seedDemo();
        }
    }

    static final class InMemoryReviewRepository implements ReviewPort {
        private final Map<String, Review> data = new LinkedHashMap<>();

        @Override
        public Optional<Review> findReview(String caseCode) {
            return Optional.ofNullable(data.get(caseCode));
        }

        @Override
        public void putReview(Review review) {
            data.put(review.caseCode(), review);
        }

        void seedDemo() {
            Instant seedFrom = Instant.EPOCH;
            data.put("CASE-01", new Review("CASE-01", ReviewStatus.IN_REVIEW, "lisi",
                    null, seedFrom));
        }
    }

    static final class InMemoryReviewCases implements CaseStatusPort {
        private final Map<String, TestCase> data = new LinkedHashMap<>();

        @Override
        public Optional<TestCase> findCase(String code) {
            return Optional.ofNullable(data.get(code));
        }

        @Override
        public void putCase(TestCase testCase) {
            data.put(testCase.code(), testCase);
        }

        void seedDemo() {
            Instant seedFrom = Instant.EPOCH;
            data.put("CASE-01", new TestCase("CASE-01", "登录-正确口令", "M01", "PRJ-AP", 1,
                    CaseStatus.DRAFT, Set.of()));
            data.put("CASE-02", new TestCase("CASE-02", "登录-错误口令", "M01", "PRJ-AP", 1,
                    CaseStatus.DRAFT, Set.of()));
        }
    }

    public record RejectBody(String comment) {
    }

    private String user(String header) {
        return authController.currentUser(header);
    }

    /**
     * 功能权限判定（FR-M02 接口侧）。
     *
     * <p>FR-M02 接口侧＋FR-M10 版本与评审：查看评审状态需 casereview:read；提交与导入需 casereview:write；通过或驳回需 casereview:decide（关键决策独立授权，同 review:decide 口径）。无权限统一 403＋统一文案。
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
            case ILLEGAL_TRANSITION -> "评审状态流转不被允许";
            case REJECT_REQUIRES_COMMENT -> "驳回必须填写意见";
            case BATCH_ATOMIC_FAILED -> "导入存在失败行，整批拒绝";
            case CASE_NOT_REVIEWED -> "对象不存在";
            case PROJECT_REQUIRED -> "缺少项目空间归属（projectCode 必填）";
            case NOT_FOUND -> "对象不存在";
        };
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("message", message);
        if (!failure.failures().isEmpty()) {
            body.put("failures", failure.failures());
        }
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    @PostMapping("/cases/{code}/review-submission")
    public ResponseEntity<?> submit(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M10 版本与评审：查看评审状态需 casereview:read；提交与导入需 casereview:write；通过或驳回需 casereview:decide（关键决策独立授权，同 review:decide 口径）。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "casereview:write");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Review r = service.submit(code, user);
            return ResponseEntity.ok(Map.of("case", code, "status", r.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/cases/{code}/review-pass")
    public ResponseEntity<?> pass(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M10 版本与评审：查看评审状态需 casereview:read；提交与导入需 casereview:write；通过或驳回需 casereview:decide（关键决策独立授权，同 review:decide 口径）。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "casereview:decide");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Review r = service.pass(code, user);
            return ResponseEntity.ok(Map.of("case", code, "status", r.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @PostMapping("/cases/{code}/review-rejection")
    public ResponseEntity<?> reject(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code, @RequestBody RejectBody body) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M10 版本与评审：查看评审状态需 casereview:read；提交与导入需 casereview:write；通过或驳回需 casereview:decide（关键决策独立授权，同 review:decide 口径）。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "casereview:decide");
        if (forbidden != null) {
            return forbidden;
        }
        try {
            Review r = service.reject(code, user, body.comment());
            return ResponseEntity.ok(Map.of("case", code, "status", r.status().label()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }

    @GetMapping("/cases/{code}/review")
    public ResponseEntity<?> review(@RequestHeader(value = "Authorization", required = false) String header,
            @PathVariable("code") String code) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M10 版本与评审：查看评审状态需 casereview:read；提交与导入需 casereview:write；通过或驳回需 casereview:decide（关键决策独立授权，同 review:decide 口径）。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "casereview:read");
        if (forbidden != null) {
            return forbidden;
        }
        return service.reviewOf(code)
                .map(r -> ResponseEntity.ok(Map.of("case", code,
                        "status", r.status().label(), "comment",
                        r.comment() == null ? "" : r.comment())))
                .orElseGet(() -> ResponseEntity.ok(Map.of("case", code,
                        "status", ReviewStatus.DRAFT.label())));
    }

    @PostMapping("/case-imports")
    public ResponseEntity<?> importCases(@RequestHeader(value = "Authorization", required = false) String header,
            @RequestBody List<Map<String, String>> rows) {
        String user = user(header);
        if (user == null) {
            return unauthorized();
        }
        // 功能权限判定（FR-M02 接口侧＋FR-M10 版本与评审：查看评审状态需 casereview:read；提交与导入需 casereview:write；通过或驳回需 casereview:decide（关键决策独立授权，同 review:decide 口径）。无权限统一 403＋统一文案。）
        ResponseEntity<?> forbidden = forbiddenIfNoPermission(user, "casereview:write");
        if (forbidden != null) {
            return forbidden;
        }
        List<ImportRow> parsed = new ArrayList<>();
        for (Map<String, String> row : rows) {
            parsed.add(new ImportRow(row.getOrDefault("code", ""),
                    row.getOrDefault("title", ""), row.getOrDefault("module", ""), row.getOrDefault("projectCode", "")));
        }
        try {
            var result = service.importCases(parsed);
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                    "imported", result.imported(), "failures", result.failures()));
        } catch (RejectedException failure) {
            return conflict(failure);
        }
    }
}
