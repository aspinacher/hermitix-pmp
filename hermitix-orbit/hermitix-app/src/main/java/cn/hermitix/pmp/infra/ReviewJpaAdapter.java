package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.mgmt.ReviewService;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface ReviewJpaRepository extends JpaRepository<ReviewEntity, String> {
}

interface ReviewCommentJpaRepository extends JpaRepository<ReviewCommentEntity, String> {

    List<ReviewCommentEntity> findByReviewCode(String reviewCode);
}

/**
 * Q1-P4：Review 域 JPA 适配器（ReviewPort＋CommentPort 双端口）。
 * 启用开关：hermitix.persistence.review=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.review", havingValue = "jpa")
class ReviewJpaAdapter implements ReviewService.ReviewPort, ReviewService.CommentPort {
    private final ReviewJpaRepository reviews;
    private final ReviewCommentJpaRepository comments;

    ReviewJpaAdapter(ReviewJpaRepository reviews, ReviewCommentJpaRepository comments) {
        this.reviews = reviews;
        this.comments = comments;
    }

    @Override
    public List<ReviewService.Review> reviews() {
        return reviews.findAll().stream().map(e -> new ReviewService.Review(
                e.code, e.targetCode, ReviewService.ReviewKind.valueOf(e.kind),
                e.owner, ReviewService.ReviewStatus.valueOf(e.status),
                e.openedAt, e.closedAt)).toList();
    }

    @Override
    public Optional<ReviewService.Review> findReview(String code) {
        return reviews.findById(code).map(e -> new ReviewService.Review(
                e.code, e.targetCode, ReviewService.ReviewKind.valueOf(e.kind),
                e.owner, ReviewService.ReviewStatus.valueOf(e.status),
                e.openedAt, e.closedAt));
    }

    @Override
    public void putReview(ReviewService.Review review) {
        ReviewEntity e = new ReviewEntity();
        e.code = review.code();
        e.targetCode = review.targetCode();
        e.kind = review.kind().name();
        e.owner = review.owner();
        e.status = review.status().name();
        e.openedAt = review.openedAt();
        e.closedAt = review.closedAt();
        reviews.save(e);
    }

    @Override
    public List<ReviewService.Comment> comments(String reviewCode) {
        if (reviewCode == null || reviewCode.isEmpty()) {
            return comments.findAll().stream().map(ReviewJpaAdapter::toComment).toList();
        }
        return comments.findByReviewCode(reviewCode).stream()
                .map(ReviewJpaAdapter::toComment).toList();
    }

    private static ReviewService.Comment toComment(ReviewCommentEntity e) {
        return new ReviewService.Comment(e.id, e.reviewCode, e.author, e.content,
                e.at, e.resolved);
    }

    @Override
    public void putComment(ReviewService.Comment c) {
        ReviewCommentEntity e = new ReviewCommentEntity();
        e.id = c.id();
        e.reviewCode = c.reviewCode();
        e.author = c.author();
        e.content = c.content();
        e.at = c.at();
        e.resolved = c.resolved();
        comments.save(e);
    }
}
