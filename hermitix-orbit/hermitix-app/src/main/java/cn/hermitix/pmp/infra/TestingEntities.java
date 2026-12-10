package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.testing.CaseService;
import cn.hermitix.pmp.testing.CaseReviewService;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Set;

/**
 * Q1-P3：testing 域 JPA 实体（cases/case_versions/executions/case_reviews 四表）。
 * members 类联合主键：case_versions＝caseCode+version 串；referencedBy 用 CSV。
 */
@Entity
@Table(name = "test_cases")
class TestCaseEntity {
    @Id
    String code;
    String title;
    String module;
    String projectCode;
    int currentVersion;
    String status;
    String referencedByCsv;
}

@Entity
@Table(name = "case_versions")
class CaseVersionEntity {
    @Id
    String id;  // caseCode + "/v" + version
    String caseCode;
    int version;
    String note;
    String author;
    Instant at;
    String stepsCsv;  // seq|action|expected 串（版本快照）
}

@Entity
@Table(name = "case_executions")
class ExecutionEntity {
    @Id
    String id;
    String caseCode;
    int caseVersion;
    String verdict;
    String executor;
    Instant at;
}

@Entity
@Table(name = "case_reviews")
class CaseReviewEntity {
    @Id
    String caseCode;
    String status;
    String reviewer;
    String comment;
    Instant at;
}
