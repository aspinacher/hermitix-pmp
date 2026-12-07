package cn.hermitix.pmp.mgmt;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 设计评审领域（M06 切片下半：FR-M06「设计评审」＋原型 m06-07 评审单／m06-09 意见）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>非法跃迁拒绝（{@link #TRANSITIONS}：OPEN→IN_REVIEW→PASSED/REJECTED 单向链，
       PASSED/REJECTED 终态零出边）；</li>
 *   <li>**驳回无意见拦截**（{@link #reject} 必须挂至少一条未解决意见——
       REJECT_REQUIRES_OPEN_COMMENT，前端拦截的领域侧承载体）；</li>
 *   <li>意见只增不删（{@link #addComment} 追加；无删改端口，resolved 是唯一可变位）；</li>
 *   <li>通过前提：无未解决意见（{@link #pass}——未解决意见未清空禁通过）。</li>
 * </ul>
 *
 * <p>与 S5 TraceabilityService 的关系：意见体（id/提出人/内容/resolved）同构，
 * 本片经 {@link CommentPort} 复用同一存储（一族文件视为一份逻辑文档的代码侧落点）。
 */
public final class ReviewService {
    /** 评审单状态（原型 m06-07 状态列）。 */
    public enum ReviewStatus {
        OPEN("待评审"), IN_REVIEW("评审中"), PASSED("已通过"), REJECTED("已驳回");

        private final String label;

        ReviewStatus(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 评审类型（原型评审类型列）。 */
    public enum ReviewKind {
        DESIGN("设计评审"), TECH("技术评审"), SECURITY("安全评审");

        private final String label;

        ReviewKind(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 评审单（对象/类型/负责人/状态）。 */
    public record Review(String code, String targetCode, ReviewKind kind,
            String owner, ReviewStatus status, Instant openedAt, Instant closedAt) {
    }

    /** 评审单状态机合法跃迁（反例：非法跃迁拒绝的单一真源）。 */
    private static final Map<ReviewStatus, Set<ReviewStatus>> TRANSITIONS = Map.of(
            ReviewStatus.OPEN, Set.of(ReviewStatus.IN_REVIEW),
            ReviewStatus.IN_REVIEW, Set.of(ReviewStatus.PASSED, ReviewStatus.REJECTED),
            ReviewStatus.PASSED, Set.of(),
            ReviewStatus.REJECTED, Set.of());

    /** 拒绝（反例消息统一，禁区分存在性）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            ILLEGAL_TRANSITION, NOT_FOUND, DUPLICATE,
            REJECT_REQUIRES_OPEN_COMMENT, PASS_REQUIRES_NO_OPEN_COMMENT
        }

        private final Reason reason;

        public RejectedException(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    /** 评审单存储端口。 */
    public interface ReviewPort {
        List<Review> reviews();

        Optional<Review> findReview(String code);

        void putReview(Review review);
    }

    /** 意见端口（与 S5 TraceabilityService 同存储）。 */
    public interface CommentPort {
        List<Comment> comments(String reviewCode);

        void putComment(Comment comment);
    }

    /** 意见体（只增不删；resolved 唯一可变位——同 S5 ReviewComment 结构）。 */
    public record Comment(String id, String reviewCode, String author,
            String content, Instant at, boolean resolved) {
    }

    private final ReviewPort reviews;
    private final CommentPort comments;
    private final Instant now;

    public ReviewService(ReviewPort reviews, CommentPort comments) {
        this(reviews, comments, Instant.now());
    }

    public ReviewService(ReviewPort reviews, CommentPort comments, Instant now) {
        this.reviews = reviews;
        this.comments = comments;
        this.now = now;
    }
    /** 发起评审（默认 OPEN；编号唯一）。 */
    public Review open(String code, String targetCode, ReviewKind kind, String owner)
            throws RejectedException {
        if (reviews.findReview(code).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        Review review = new Review(code, targetCode, kind, owner, ReviewStatus.OPEN, now, null);
        reviews.putReview(review);
        return review;
    }

    /** 流转（反例：非法跃迁拒绝；合法边见 TRANSITIONS）。 */
    public Review transition(String code, ReviewStatus target)
            throws RejectedException {
        Review current = reviews.findReview(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        Set<ReviewStatus> allowed = TRANSITIONS.getOrDefault(current.status(), Set.of());
        if (!allowed.contains(target)) {
            throw new RejectedException(RejectedException.Reason.ILLEGAL_TRANSITION);
        }
        Review next = new Review(current.code(), current.targetCode(), current.kind(),
                current.owner(), target, current.openedAt(),
                target == ReviewStatus.PASSED || target == ReviewStatus.REJECTED ? now
                        : current.closedAt());
        reviews.putReview(next);
        return next;
    }

    /**
     * 驳回（反例：驳回无意见拦截）。
     *
     * <p>必须挂至少一条**未解决**意见——原型 m06-07「驳回无意见→前端拦截」的
     * 领域侧承载体：全部意见已解决的驳回视为无依据驳回，拒。
     */
    public Review reject(String code) throws RejectedException {
        Review current = reviews.findReview(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        boolean hasOpen = openComments(code) > 0;
        if (!hasOpen) {
            throw new RejectedException(
                    RejectedException.Reason.REJECT_REQUIRES_OPEN_COMMENT);
        }
        return transition(code, ReviewStatus.REJECTED);
    }

    /**
     * 通过（反例：未解决意见未清空禁通过）。
     */
    public Review pass(String code) throws RejectedException {
        reviews.findReview(code)
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        if (openComments(code) > 0) {
            throw new RejectedException(
                    RejectedException.Reason.PASS_REQUIRES_NO_OPEN_COMMENT);
        }
        return transition(code, ReviewStatus.PASSED);
    }

    /** 意见追加（只增不删；无删改端口）。 */
    public Comment addComment(String id, String reviewCode, String author, String content) {
        Comment comment = new Comment(id, reviewCode, author, content, now, false);
        comments.putComment(comment);
        return comment;
    }

    /** 意见 resolved 标记（唯一可变位；同 S5 口径）。 */
    public Comment resolveComment(String id, boolean resolved)
            throws RejectedException {
        Comment current = comments.comments("").stream()
                .filter(c -> c.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new RejectedException(RejectedException.Reason.NOT_FOUND));
        Comment next = new Comment(current.id(), current.reviewCode(), current.author(),
                current.content(), current.at(), resolved);
        comments.putComment(next);
        return next;
    }

    private long openComments(String reviewCode) {
        return comments.comments(reviewCode).stream().filter(c -> !c.resolved()).count();
    }

    /** 评审单列表。 */
    public List<Review> reviews() {
        return List.copyOf(reviews.reviews());
    }

    /** 意见列表（原型 m06-09 列表；只读直出）。 */
    public List<Comment> comments(String reviewCode) {
        return List.copyOf(comments.comments(reviewCode));
    }
}
