package cn.hermitix.pmp.mgmt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.mgmt.ReviewService.Comment;
import cn.hermitix.pmp.mgmt.ReviewService.CommentPort;
import cn.hermitix.pmp.mgmt.ReviewService.RejectedException;
import cn.hermitix.pmp.mgmt.ReviewService.RejectedException.Reason;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReviewServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final InMemoryReviews reviews = new InMemoryReviews();
    private final InMemoryComments comments = new InMemoryComments();
    private ReviewService service;

    private static final class InMemoryReviews implements ReviewPort {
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
    }

    private static final class InMemoryComments implements CommentPort {
        private final List<Comment> data = new ArrayList<>();

        @Override
        public List<Comment> comments(String reviewCode) {
            if (reviewCode == null || reviewCode.isEmpty()) {
                return List.copyOf(data);  // 空 reviewCode＝全量（resolve 检索用）
            }
            return data.stream().filter(c -> c.reviewCode().equals(reviewCode)).toList();
        }

        @Override
        public void putComment(Comment comment) {
            data.removeIf(c -> c.id().equals(comment.id()));
            data.add(comment);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        service = new ReviewService(reviews, comments, NOW);
        service.open("RV-1", "DSN-M06-01", ReviewKind.DESIGN, "zhangqm");
    }

    @Test
    @DisplayName("正例：发起默认 OPEN；流转 IN_REVIEW 合法")
    void openAndTransition() throws Exception {
        assertEquals(ReviewStatus.OPEN,
                reviews.findReview("RV-1").orElseThrow().status());
        assertEquals(ReviewStatus.IN_REVIEW,
                service.transition("RV-1", ReviewStatus.IN_REVIEW).status());
    }

    @Test
    @DisplayName("反例：非法跃迁拒绝（OPEN→PASSED 直跃拒；PASSED 终态零出边）")
    void illegalTransitionsRejected() throws Exception {
        RejectedException skip = assertThrows(RejectedException.class,
                () -> service.transition("RV-1", ReviewStatus.PASSED));
        assertEquals(Reason.ILLEGAL_TRANSITION, skip.reason());
        service.transition("RV-1", ReviewStatus.IN_REVIEW);
        service.pass("RV-1");
        RejectedException terminal = assertThrows(RejectedException.class,
                () -> service.transition("RV-1", ReviewStatus.IN_REVIEW));
        assertEquals(Reason.ILLEGAL_TRANSITION, terminal.reason());
    }

    @Test
    @DisplayName("反例核心：驳回无意见拦截（无未解决意见禁驳回）")
    void rejectRequiresOpenComment() throws Exception {
        service.transition("RV-1", ReviewStatus.IN_REVIEW);
        RejectedException noComment = assertThrows(RejectedException.class,
                () -> service.reject("RV-1"));
        assertEquals(Reason.REJECT_REQUIRES_OPEN_COMMENT, noComment.reason());
        service.addComment("C-1", "RV-1", "lisi", "缺验收口径");
        Review rejected = service.reject("RV-1");
        assertEquals(ReviewStatus.REJECTED, rejected.status());
    }

    @Test
    @DisplayName("反例：意见全解决后禁驳回（无依据驳回同样拦）")
    void rejectBlockedWhenAllResolved() throws Exception {
        service.transition("RV-1", ReviewStatus.IN_REVIEW);
        service.addComment("C-1", "RV-1", "lisi", "缺验收口径");
        service.resolveComment("C-1", true);
        RejectedException blocked = assertThrows(RejectedException.class,
                () -> service.reject("RV-1"));
        assertEquals(Reason.REJECT_REQUIRES_OPEN_COMMENT, blocked.reason());
    }

    @Test
    @DisplayName("反例：有未解决意见禁通过（PASS_REQUIRES_NO_OPEN_COMMENT）")
    void passRequiresNoOpenComment() throws Exception {
        service.transition("RV-1", ReviewStatus.IN_REVIEW);
        service.addComment("C-1", "RV-1", "lisi", "口径待确认");
        RejectedException blocked = assertThrows(RejectedException.class,
                () -> service.pass("RV-1"));
        assertEquals(Reason.PASS_REQUIRES_NO_OPEN_COMMENT, blocked.reason());
        service.resolveComment("C-1", true);
        Review passed = service.pass("RV-1");
        assertEquals(ReviewStatus.PASSED, passed.status());
    }

    @Test
    @DisplayName("正反闭环：意见 append-only——resolve 只改标志位，原文与条数不变")
    void commentAppendOnlyResolveKeepsText() throws Exception {
        service.addComment("C-1", "RV-1", "lisi", "口径待确认");
        Comment resolved = service.resolveComment("C-1", true);
        assertTrue(resolved.resolved());
        assertEquals("口径待确认", resolved.content());
        assertEquals(1, service.comments("RV-1").size());
        RejectedException missing = assertThrows(RejectedException.class,
                () -> service.resolveComment("C-NO", true));
        assertEquals(Reason.NOT_FOUND, missing.reason());
    }

    @Test
    @DisplayName("反例：流转不存在的评审单 404 语义（NOT_FOUND）")
    void transitionMissingReview() {
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.transition("RV-NO", ReviewStatus.IN_REVIEW));
        assertEquals(Reason.NOT_FOUND, failure.reason());
    }
}
