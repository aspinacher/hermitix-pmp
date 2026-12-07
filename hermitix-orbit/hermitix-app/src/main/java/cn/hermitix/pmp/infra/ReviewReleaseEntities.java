package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.mgmt.ReviewService;
import cn.hermitix.pmp.release.ReleaseService;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** Q1-P4：Review（mgmt）＋release 域 JPA 实体。 */
@Entity
@Table(name = "mgmt_reviews")
class ReviewEntity {
    @Id
    String code;
    String targetCode;
    String kind;
    String owner;
    String status;
    Instant openedAt;
    Instant closedAt;
}

@Entity
@Table(name = "mgmt_review_comments")
class ReviewCommentEntity {
    @Id
    String id;
    String reviewCode;
    String author;
    String content;
    Instant at;
    boolean resolved;
}

@Entity
@Table(name = "release_orders")
class ReleaseOrderEntity {
    @Id
    String code;
    String version;
    String environment;
    String status;
    String projectCode;
    String openDefectsCsv;
    String releaser;
    Instant releasedAt;
}

@Entity
@Table(name = "release_check_items")
class CheckItemEntity {
    @Id
    String id;  // releaseCode + "/" + itemCode
    String releaseCode;
    String itemCode;
    String title;
    String criteria;
    String status;
    String confirmer;
    Instant confirmedAt;
}

@Entity
@Table(name = "release_acceptance_items")
class AcceptanceItemEntity {
    @Id
    String id;  // acceptanceCode + "/" + requirementCode
    String acceptanceCode;
    String requirementCode;
    String verdict;
    Instant signedAt;
    String signer;
}

@Entity
@Table(name = "release_acceptances")
class AcceptanceEntity {
    @Id
    String code;
    String releaseCode;
    boolean completed;
}

@Entity
@Table(name = "release_retrospectives")
class RetrospectiveEntity {
    @Id
    String id;  // releaseCode + "/" + retroCode
    String releaseCode;
    String retroCode;
}
