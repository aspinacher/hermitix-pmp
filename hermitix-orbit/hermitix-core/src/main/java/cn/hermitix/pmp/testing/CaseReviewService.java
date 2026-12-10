package cn.hermitix.pmp.testing;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 用例评审领域（QA-02 切片；FR-M10「版本与评审」＋原型 m10-03 评审状态机）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>非法跃迁拒绝（{@link #TRANSITIONS}：DRAFT→IN_REVIEW→PASSED/REJECTED 单向链，
       终态零出边——禁从已通过退回评审中）；</li>
 *   <li>驳回必填意见（{@link #reject} 无意见拒——REJECT_REQUIRES_COMMENT，
       同 MGMT-04 评审单口径）；</li>
 *   <li>批量导入原子性（{link #importCases}：一行失败即整批拒——
       BATCH_ATOMIC_FAILED，失败行报告明示，禁部分导入静默）；</li>
 *   <li>评审结论驱动用例状态（通过→APPROVED／驳回→DRAFT 重提）。</li>
 * </ul>
 */
public final class CaseReviewService {
    /** 评审状态（原型 m10-03 评审状态列）。 */
    public enum ReviewStatus {
        DRAFT("未提交"), IN_REVIEW("评审中"), PASSED("已通过"), REJECTED("已驳回");

        private final String label;

        ReviewStatus(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 评审记录（用例×状态×结论×意见）。 */
    public record Review(String caseCode, ReviewStatus status, String reviewer,
            String comment, Instant at) {
    }

    /** 导入行（编号/标题/模块）。 */
    public record ImportRow(String code, String title, String module, String projectCode) {
        public ImportRow {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(title, "title");
        }
    }

    /** 导入结果（成功条数＋失败行报告）。 */
    public record ImportResult(int imported, List<String> failures) {
    }

    /** 评审状态机合法跃迁（反例：非法跃迁拒绝的单一真源）。 */
    private static final Map<ReviewStatus, Set<ReviewStatus>> TRANSITIONS = Map.of(
            ReviewStatus.DRAFT, Set.of(ReviewStatus.IN_REVIEW),
            ReviewStatus.IN_REVIEW, Set.of(ReviewStatus.PASSED, ReviewStatus.REJECTED),
            ReviewStatus.PASSED, Set.of(),
            ReviewStatus.REJECTED, Set.of());

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, ILLEGAL_TRANSITION, REJECT_REQUIRES_COMMENT,
            BATCH_ATOMIC_FAILED, CASE_NOT_REVIEWED, PROJECT_REQUIRED
        }

        private final Reason reason;
        private final List<String> failures;

        public RejectedException(Reason reason) {
            super(reason.name());
            this.reason = reason;
            this.failures = List.of();
        }

        /** 批量原子失败：失败行报告随异常透出（禁部分导入静默）。 */
        public RejectedException(Reason reason, List<String> failures) {
            super(reason.name() + ": " + String.join("；", failures));
            this.reason = reason;
            this.failures = List.copyOf(failures);
        }

        public Reason reason() {
            return reason;
        }

        /** 失败行报告（仅 BATCH_ATOMIC_FAILED 有内容）。 */
        public List<String> failures() {
            return failures;
        }
    }

    /** 评审存储端口。 */
    public interface ReviewPort {
        Optional<Review> findReview(String caseCode);

        void putReview(Review review);
    }

    /** 用例状态端口（评审结论驱动用例状态——复用 S9 CaseService 端口族）。 */
    public interface CaseStatusPort {
        Optional<CaseService.TestCase> findCase(String code);

        void putCase(CaseService.TestCase testCase);
    }

    private final ReviewPort reviews;
    private final CaseStatusPort cases;
    private final Instant now;

    public CaseReviewService(ReviewPort reviews, CaseStatusPort cases) {
        this(reviews, cases, Instant.now());
    }

    public CaseReviewService(ReviewPort reviews, CaseStatusPort cases, Instant now) {
        this.reviews = reviews;
        this.cases = cases;
        this.now = now;
    }
    /**
     * 提交评审（反例：非法跃迁拒绝；DRAFT→IN_REVIEW 合法）。
     */
    public Review submit(String caseCode, String reviewer)
            throws RejectedException {
        cases.findCase(caseCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        Review current = reviews.findReview(caseCode).orElse(null);
        ReviewStatus from = current == null ? ReviewStatus.DRAFT : current.status();
        return transition(caseCode, from, ReviewStatus.IN_REVIEW, reviewer, null);
    }

    /**
     * 评审通过（反例：非法跃迁拒绝；通过后驱动用例状态→APPROVED）。
     */
    public Review pass(String caseCode, String reviewer) throws RejectedException {
        cases.findCase(caseCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        Review current = reviews.findReview(caseCode).orElse(null);
        ReviewStatus from = current == null ? ReviewStatus.DRAFT : current.status();
        return transition(caseCode, from, ReviewStatus.PASSED, reviewer, null);
    }

    /**
     * 评审驳回（反例①：非法跃迁；反例②：驳回必填意见）。
     *
     * <p>驳回必填意见（同 MGMT-04 评审单口径——无意见驳回＝无依据驳回）；
     * 驳回后驱动用例状态回 DRAFT（重提）。
     */
    public Review reject(String caseCode, String reviewer, String comment)
            throws RejectedException {
        cases.findCase(caseCode)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (comment == null || comment.isBlank()) {
            throw new RejectedException(RejectedException.Reason.REJECT_REQUIRES_COMMENT);
        }
        Review current = reviews.findReview(caseCode).orElse(null);
        ReviewStatus from = current == null ? ReviewStatus.DRAFT : current.status();
        return transition(caseCode, from, ReviewStatus.REJECTED, reviewer, comment);
    }

    private Review transition(String caseCode, ReviewStatus from, ReviewStatus target,
            String reviewer, String comment) throws RejectedException {
        Set<ReviewStatus> allowed = TRANSITIONS.getOrDefault(from, Set.of());
        if (!allowed.contains(target)) {
            throw new RejectedException(RejectedException.Reason.ILLEGAL_TRANSITION);
        }
        Review next = new Review(caseCode, target, reviewer, comment, now);
        reviews.putReview(next);
        // 评审结论驱动用例状态（通过→APPROVED；驳回→DRAFT 重提）
        cases.findCase(caseCode).ifPresent(c -> {
            CaseService.CaseStatus status = target == ReviewStatus.PASSED
                    ? CaseService.CaseStatus.APPROVED
                    : target == ReviewStatus.REJECTED
                            ? CaseService.CaseStatus.DRAFT
                            : c.status();
            cases.putCase(new CaseService.TestCase(c.code(), c.title(), c.module(), c.projectCode(),
                    c.currentVersion(), status, c.referencedBy()));
        });
        return next;
    }

    /**
     * 批量导入（反例：原子性——一行失败即整批拒）。
     *
     * <p>任一行为空/编号重复/用例已存在即整批拒（BATCH_ATOMIC_FAILED）并附
     * 失败行报告；**禁部分导入静默成功**（导入要么全落要么全落空）。
     */
    public ImportResult importCases(List<ImportRow> rows)
            throws RejectedException {
        List<String> failures = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            ImportRow row = rows.get(i);
            String where = "第 " + (i + 1) + " 行";
            if (row.code() == null || row.code().isBlank()) {
                failures.add(where + "：编号为空");
                continue;
            }
            if (row.title() == null || row.title().isBlank()) {
                failures.add(where + "：标题为空");
                continue;
            }
            if (!seen.add(row.code())) {
                failures.add(where + "：编号批内重复（" + row.code() + "）");
                continue;
            }
            if (cases.findCase(row.code()).isPresent()) {
                failures.add(where + "：用例已存在（" + row.code() + "）");
            }
        }
        for (ImportRow row : rows) {
            if (row.projectCode() == null || row.projectCode().isBlank()) {
                throw new RejectedException(RejectedException.Reason.PROJECT_REQUIRED);
            }
        }
        if (!failures.isEmpty()) {
            // 原子性：一行失败即整批拒，失败行报告随异常透出（API 层原样下发）
            throw new RejectedException(RejectedException.Reason.BATCH_ATOMIC_FAILED,
                    failures);
        }
        for (ImportRow row : rows) {
            cases.putCase(new CaseService.TestCase(row.code(), row.title(),
                    row.module(), row.projectCode(), 0, CaseService.CaseStatus.DRAFT, Set.of()));
        }
        return new ImportResult(rows.size(), List.of());
    }

    /** 评审记录查询（反查当前态）。 */
    public Optional<Review> reviewOf(String caseCode) {
        return reviews.findReview(caseCode);
    }
}
