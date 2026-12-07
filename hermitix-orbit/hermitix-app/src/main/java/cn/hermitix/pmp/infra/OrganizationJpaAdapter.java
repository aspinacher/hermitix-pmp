package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.org.OrganizationService;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

/**
 * Q1-P2：org 域 JPA 适配器（实现 core Repository 端口）。
 * 启用开关：hermitix.persistence.org=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.org", havingValue = "jpa")
class OrganizationJpaAdapter implements OrganizationService.Repository {
    private final OrganizationJpaRepository organizations;
    private final ProjectJpaRepository projects;
    private final MemberJpaRepository members;

    OrganizationJpaAdapter(OrganizationJpaRepository organizations,
            ProjectJpaRepository projects, MemberJpaRepository members) {
        this.organizations = organizations;
        this.projects = projects;
        this.members = members;
    }

    private static String memberId(String projectCode, String username) {
        return projectCode + "/" + username;
    }

    @Override
    public List<OrganizationService.Organization> organizations() {
        return organizations.findAll().stream()
                .map(e -> new OrganizationService.Organization(e.code, e.name)).toList();
    }

    @Override
    public List<OrganizationService.Project> projects() {
        return projects.findAll().stream().map(e -> new OrganizationService.Project(
                e.code, e.orgCode, e.name, e.owner,
                OrganizationService.ProjectStatus.valueOf(e.status))).toList();
    }

    @Override
    public List<OrganizationService.MemberAssignment> members(String projectCode) {
        return members.findAll().stream()
                .filter(e -> e.projectCode.equals(projectCode))
                .map(e -> new OrganizationService.MemberAssignment(e.projectCode,
                        e.username, e.joinedAt, e.leftAt)).toList();
    }

    @Override
    public void addOrganization(OrganizationService.Organization o) {
        OrganizationEntity e = new OrganizationEntity();
        e.code = o.code();
        e.name = o.name();
        organizations.save(e);
    }

    @Override
    public void addProject(OrganizationService.Project p) {
        ProjectEntity e = new ProjectEntity();
        e.code = p.code();
        e.orgCode = p.orgCode();
        e.name = p.name();
        e.owner = p.owner();
        e.status = p.status().name();
        projects.save(e);
    }

    @Override
    public void addMember(OrganizationService.MemberAssignment m) {
        MemberEntity e = new MemberEntity();
        e.id = memberId(m.projectCode(), m.username());
        e.projectCode = m.projectCode();
        e.username = m.username();
        e.joinedAt = m.joinedAt();
        e.leftAt = m.leftAt();
        members.save(e);
    }

    @Override
    public void updateMember(OrganizationService.MemberAssignment m) {
        addMember(m);  // 联合主键 upsert
    }

    @Override
    public Optional<OrganizationService.Project> findProject(String code) {
        return projects.findById(code).map(e -> new OrganizationService.Project(
                e.code, e.orgCode, e.name, e.owner,
                OrganizationService.ProjectStatus.valueOf(e.status)));
    }
}

interface OrganizationJpaRepository extends JpaRepository<OrganizationEntity, String> {
}

interface ProjectJpaRepository extends JpaRepository<ProjectEntity, String> {
}

interface MemberJpaRepository extends JpaRepository<MemberEntity, String> {
}
