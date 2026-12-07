package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.org.OrganizationService;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Q1-P2：org 域 JPA 实体（organizations/projects/members 三表）。
 */
@Entity
@Table(name = "organizations")
class OrganizationEntity {
    @Id
    String code;
    String name;
}

@Entity
@Table(name = "projects")
class ProjectEntity {
    @Id
    String code;
    String orgCode;
    String name;
    String owner;
    String status;
}

@Entity
@Table(name = "members")
class MemberEntity {
    @Id
    String id;  // projectCode + "/" + username（联合主键简化为串）
    String projectCode;
    String username;
    Instant joinedAt;
    Instant leftAt;
}

