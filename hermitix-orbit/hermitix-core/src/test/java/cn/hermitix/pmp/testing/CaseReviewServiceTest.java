package cn.hermitix.pmp.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.testing.CaseReviewService.ImportResult;
import cn.hermitix.pmp.testing.CaseReviewService.ImportRow;
import cn.hermitix.pmp.testing.CaseReviewService.RejectedException;
import cn.hermitix.pmp.testing.CaseReviewService.RejectedException.Reason;
import cn.hermitix.pmp.testing.CaseReviewService.Review;
import cn.hermitix.pmp.testing.CaseReviewService.ReviewPort;
import cn.hermitix.pmp.testing.CaseReviewService.ReviewStatus;
import cn.hermitix.pmp.testing.CaseReviewService.CaseStatusPort;
import cn.hermitix.pmp.testing.CaseService.CaseStatus;
import cn.hermitix.pmp.testing.CaseService.TestCase;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CaseReviewServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final InMemoryReviews reviews = new InMemoryReviews();
    private final InMemoryCases cases = new InMemoryCases();
    private CaseReviewService service;

    private static final class InMemoryReviews implements ReviewPort {
        private final Map<String, Review> data = new LinkedHashMap<>();

        @Override
        public Optional<Review> findReview(String caseCode) {
            return Optional.ofNullable(data.get(caseCode));
        }

        @Override
        public void putReview(Review review) {
            data.put(review.caseCode(), review);
        }
    }

    private static final class InMemoryCases implements CaseStatusPort {
        private final Map<String, TestCase> data = new LinkedHashMap<>();

        @Override
        public Optional<TestCase> findCase(String code) {
            return Optional.ofNullable(data.get(code));
        }

        @Override
        public void putCase(TestCase testCase) {
            data.put(testCase.code(), testCase);
        }
    }

    @BeforeEach
    void setUp() {
        service = new CaseReviewService(reviews, cases, NOW);
        cases.putCase(new TestCase("CASE-01", "登录", "M01", "PRJ-AP", 1, CaseStatus.DRAFT, Set.of()));
    }

    @Test
    @DisplayName("正例：提交评审→IN_REVIEW；通过→PASSED 且驱动用例 APPROVED")
    void passDrivesCaseApproved() throws Exception {
        service.submit("CASE-01", "lisi");
        assertEquals(ReviewStatus.IN_REVIEW,
                service.reviewOf("CASE-01").orElseThrow().status());
        service.pass("CASE-01", "lisi");
        assertEquals(ReviewStatus.PASSED,
                service.reviewOf("CASE-01").orElseThrow().status());
        assertEquals(CaseStatus.APPROVED,
                cases.findCase("CASE-01").orElseThrow().status());
    }

    @Test
    @DisplayName("反例：非法跃迁拒绝（DRAFT→PASSED 直跃拒；PASSED 终态零出边）")
    void illegalTransitionsRejected() throws Exception {
        RejectedException skip = assertThrows(RejectedException.class,
                () -> service.pass("CASE-01", "lisi"));
        assertEquals(Reason.ILLEGAL_TRANSITION, skip.reason());
        service.submit("CASE-01", "lisi");
        service.pass("CASE-01", "lisi");
        RejectedException terminal = assertThrows(RejectedException.class,
                () -> service.submit("CASE-01", "lisi"));
        assertEquals(Reason.ILLEGAL_TRANSITION, terminal.reason());
    }

    @Test
    @DisplayName("反例：驳回必填意见（无意见拒；有意见驳回且用例回 DRAFT）")
    void rejectRequiresComment() throws Exception {
        service.submit("CASE-01", "lisi");
        RejectedException noComment = assertThrows(RejectedException.class,
                () -> service.reject("CASE-01", "lisi", "  "));
        assertEquals(Reason.REJECT_REQUIRES_COMMENT, noComment.reason());
        service.reject("CASE-01", "lisi", "缺负面用例");
        assertEquals(ReviewStatus.REJECTED,
                service.reviewOf("CASE-01").orElseThrow().status());
        assertEquals(CaseStatus.DRAFT,
                cases.findCase("CASE-01").orElseThrow().status());
    }

    @Test
    @DisplayName("反例：批量导入原子性——一行失败整批拒＋失败行报告（禁部分导入）")
    void batchImportAtomic() {
        List<ImportRow> rows = List.of(
                new ImportRow("CASE-A", "用例A", "M01", "PRJ-AP"),
                new ImportRow("", "空编号", "M01", "PRJ-AP"),
                new ImportRow("CASE-01", "已存在", "M01", "PRJ-AP"),
                new ImportRow("CASE-B", "用例B", "M01", "PRJ-AP"),
                new ImportRow("CASE-A", "批内重复", "M01", "PRJ-AP"));
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.importCases(rows));
        assertEquals(Reason.BATCH_ATOMIC_FAILED, failure.reason());
        // 失败行报告明示 3 类问题（空编号/已存在/批内重复）
        assertEquals(3, failure.failures().size());
        assertTrue(failure.failures().stream().anyMatch(f -> f.contains("编号为空")));
        assertTrue(failure.failures().stream().anyMatch(f -> f.contains("已存在")));
        assertTrue(failure.failures().stream().anyMatch(f -> f.contains("批内重复")));
        // 原子性：一条都没落（合法行 CASE-A/CASE-B 也未导入）
        assertFalse(cases.findCase("CASE-A").isPresent());
        assertFalse(cases.findCase("CASE-B").isPresent());
    }

    @Test
    @DisplayName("正例：批量导入全合法即全落（imported=行数）")
    void batchImportAllSucceed() throws Exception {
        ImportResult result = service.importCases(List.of(
                new ImportRow("CASE-X1", "X1", "M01", "PRJ-AP"),
                new ImportRow("CASE-X2", "X2", "M02", "PRJ-AP")));
        assertEquals(2, result.imported());
        assertTrue(result.failures().isEmpty());
        assertEquals(CaseStatus.DRAFT,
                cases.findCase("CASE-X1").orElseThrow().status());
    }
}
