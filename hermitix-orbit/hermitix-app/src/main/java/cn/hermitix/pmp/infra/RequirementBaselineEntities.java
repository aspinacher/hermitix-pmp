package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.mgmt.RequirementBaselineService;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Q1-P4：mgmt 域 JPA 实体（requirements/baselines/change_requests/design_baselines 四表）。
 */
@Entity
@Table(name = "mgmt_requirements")
class RequirementEntity {
    @Id
    String code;
    String title;
    String level;
    String status;
    String proposer;
    Instant updatedAt;
    String referencedByCsv;
}

@Entity
@Table(name = "mgmt_baselines")
class BaselineSnapshotEntity {
    @Id
    String baselineCode;
    String domain;
    int version;
    String projectCode;
    Instant baselinedAt;
    String operator;
    String itemsCsv;
    String contentHash;
}

@Entity
@Table(name = "mgmt_change_requests")
class ChangeRequestEntity {
    @Id
    String id;
    String baselineCode;
    String reason;
    String applicant;
    Instant filedAt;
    String status;
}

@Entity
@Table(name = "mgmt_design_baselines")
class DesignBaselineEntity {
    @Id
    String code;
    String designRef;
    String status;
    Instant submittedAt;
    String operator;
    String rejectReason;
}
