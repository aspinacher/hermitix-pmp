package cn.hermitix.pmp.org;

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
 * 组织与项目领域（M01 平台壳与认证切片的组织面；FR-M01「组织项目、成员」验收点）。
 *
 * <p>三条验收点的机器化落点：
 * <ul>
 *   <li>组织维度项目列表＋创建（{@link #projects}／{@link #createProject}）；</li>
 *   <li>非成员不见项目：列表按成员关系裁剪（{@link Visibility#VISIBLE}／{@link Visibility#HIDDEN}），
 *       且裁剪后不得泄露「存在但不可见」——总数/条目对非成员与空结果不可区分；</li>
 *   <li>项目成员增删＋角色分配即时生效（加入即具备角色授权；移出即失效，无滞后）。</li>
 * </ul>
 *
 * <p>与 M02 的关系：成员角色分配经 {@link MemberRolePort} 落到 M02 授权（解法 §3.3.1：
 * M01 被各上下文经 Open Host Service 调用；M02 授权经 Published Language 判定）——本片只交付
 * 「成员×角色」事实的记录与查询，「角色→权限点」映射归 M02 切片（已交付）。
 */
public final class OrganizationService {
    /** 项目对调用方的可见性（条目裁剪语义，禁外泄存在性）。 */
    public enum Visibility {
        VISIBLE("可见"), HIDDEN("不可见（裁剪，等同不存在）");

        private final String label;

        Visibility(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 项目状态（原型 m01-05 列）。 */
    public enum ProjectStatus {
        ACTIVE("进行中"), ARCHIVED("已归档");

        private final String label;

        ProjectStatus(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** 组织（顶层容器；code 小写连字符）。 */
    public record Organization(String code, String name) {
        public Organization {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(name, "name");
            if (!code.matches("[a-z][a-z0-9-]*")) {
                throw new IllegalArgumentException("组织编码须为小写连字符形式: " + code);
            }
        }
    }

    /** 项目（编号 org 维度，负责人＋状态）。 */
    public record Project(String code, String orgCode, String name, String owner, ProjectStatus status) {
        public Project {
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(orgCode, "orgCode");
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(owner, "owner");
            Objects.requireNonNull(status, "status");
        }
    }

    /** 成员事实（账号×项目；加入时刻；撤销时刻为空＝在册）。 */
    public record MemberAssignment(String projectCode, String username,
            Instant joinedAt, Instant leftAt) {
        public boolean activeAt(Instant at) {
            return !at.isBefore(joinedAt) && (leftAt == null || at.isBefore(leftAt));
        }
    }

    /** 
     * 项目对某账号的视图（裁剪后）。
     *
     * <p>反例核心：对非成员返回 {@link Visibility#HIDDEN} 且不带任何项目字段——
     * 调用方（API/页面）只能渲染「不存在」，禁据 HIDDEN 反推项目存在。
     */
    public record ProjectView(Project project, Visibility visibility, List<MemberAssignment> members) {
        static ProjectView hidden() {
            return new ProjectView(null, Visibility.HIDDEN, List.of());
        }
    }

    /** 成员操作被拒（非成员越权/重复加入/移出不存在成员等）。 */
    public static final class MemberOperationException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_MEMBER, ALREADY_MEMBER, MEMBER_NOT_FOUND, PROJECT_NOT_FOUND, ORG_NOT_FOUND,
            LAST_OWNER_CANNOT_LEAVE, ROLE_NOT_ASSIGNED
        }

        private final Reason reason;

        public MemberOperationException(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    /** 组织/项目/成员存储端口（内存实现供测试；持久化按 Q1 排期）。 */
    public interface Repository {
        List<Organization> organizations();

        List<Project> projects();

        List<MemberAssignment> members(String projectCode);

        void addOrganization(Organization organization);

        void addProject(Project project);

        void addMember(MemberAssignment assignment);

        void updateMember(MemberAssignment assignment);

        Optional<Project> findProject(String code);
    }

    /** 成员×角色落地端口（M02 切片，经 Published Language：本片只记录事实）。 */
    public interface MemberRolePort {
        void onMemberAdded(String projectCode, String username, String roleCode);

        void onMemberRemoved(String projectCode, String username);
    }

    private final Repository repository;
    private final MemberRolePort memberRoles;
    private final Instant now;

    public OrganizationService(Repository repository, MemberRolePort memberRoles) {
        this(repository, memberRoles, Instant.now());
    }

    /** now 可注入（测试时钟）。 */
    public OrganizationService(Repository repository, MemberRolePort memberRoles, Instant now) {
        this.repository = repository;
        this.memberRoles = memberRoles;
        this.now = now;
    }

    /** 组织列表（原型 m01-05 组织维度筛选输入）。 */
    public List<Organization> organizations() {
        return List.copyOf(repository.organizations());
    }

    /**
     * 项目列表（按调用方成员关系裁剪）。
     *
     * <p>FR-M01 反例「非成员不见项目」：非成员项目不进结果集（条目裁剪语义）；
     * 对非成员的返回与「项目不存在」在调用侧不可区分（无计数、无占位）。
     */
    public List<Project> projects(String username, String orgCode) {
        Set<String> visible = visibleProjectsFor(username);
        return repository.projects().stream()
                .filter(p -> visible.contains(p.code()))
                .filter(p -> orgCode == null || orgCode.isBlank() || p.orgCode().equals(orgCode))
                .toList();
    }

    private Set<String> visibleProjectsFor(String username) {
        Set<String> visible = new LinkedHashSet<>();
        for (Project project : repository.projects()) {
            boolean member = repository.members(project.code()).stream()
                    .anyMatch(m -> m.username().equals(username) && m.activeAt(now));
            if (member) {
                visible.add(project.code());
            }
        }
        return visible;
    }

    /** 创建项目（创建者自动成为首个成员＝负责人）。 */
    public Project createProject(String orgCode, String code, String name, String owner)
            throws MemberOperationException {
        if (repository.organizations().stream().noneMatch(o -> o.code().equals(orgCode))) {
            throw new MemberOperationException(MemberOperationException.Reason.ORG_NOT_FOUND);
        }
        if (repository.findProject(code).isPresent()) {
            throw new MemberOperationException(MemberOperationException.Reason.PROJECT_NOT_FOUND);
        }
        Project project = new Project(code, orgCode, name, owner, ProjectStatus.ACTIVE);
        repository.addProject(project);
        repository.addMember(new MemberAssignment(code, owner, now, null));
        // M02 联动（2026-12-08 治理批修真实缺陷）：创建者此时**无角色码**，原实现传 null 联动，
        // 导致 M02 写入空角色码的成员角色记录（污染角色真源，并使后续授权写入 NPE）。
        // 无角色码即无角色可授——不联动（角色由后续显式分配动作授予）。
        // 组织域创建流程不携带角色码，故此处不触发 M02 联动（角色由后续显式分配动作授予）。
        return project;
    }

    /**
     * 项目视图（成员见全量；非成员 HIDDEN 且零字段）。
     *
     * <p>空间壳（原型 m01-06「非成员 403 不泄露」）的领域依据：HIDDEN 不带
     * Project 实例与成员列表，调用方只能渲染不存在语义。
     */
    public ProjectView view(String projectCode, String username) {
        Optional<Project> found = repository.findProject(projectCode);
        if (found.isEmpty()) {
            return ProjectView.hidden();
        }
        List<MemberAssignment> active = repository.members(projectCode).stream()
                .filter(m -> m.activeAt(now)).toList();
        boolean member = active.stream().anyMatch(m -> m.username().equals(username));
        if (!member) {
            return ProjectView.hidden();
        }
        return new ProjectView(found.get(), Visibility.VISIBLE, active);
    }

    /**
     * 添加成员（加入即具备角色授权——即时生效，无滞后）。
     *
     * <p>反例：重复加入拒（ALREADY_MEMBER）；项目不存在拒（HIDDEN 语义一致）。
     */
    public MemberAssignment addMember(String projectCode, String username, String roleCode)
            throws MemberOperationException {
        if (repository.findProject(projectCode).isEmpty()) {
            throw new MemberOperationException(MemberOperationException.Reason.PROJECT_NOT_FOUND);
        }
        boolean already = repository.members(projectCode).stream()
                .anyMatch(m -> m.username().equals(username) && m.activeAt(now));
        if (already) {
            throw new MemberOperationException(MemberOperationException.Reason.ALREADY_MEMBER);
        }
        MemberAssignment assignment = new MemberAssignment(projectCode, username, now, null);
        repository.addMember(assignment);
        memberRoles.onMemberAdded(projectCode, username, roleCode);
        return assignment;
    }

    /**
     * 移出成员（即时失效）。
     *
     * <p>反例：移出非在册成员拒（MEMBER_NOT_FOUND，消息禁区分项目不存在）；
     * 最后一个负责人不得退出（防项目无主，LAST_OWNER_CANNOT_LEAVE）。
     */
    public void removeMember(String projectCode, String username)
            throws MemberOperationException {
        List<MemberAssignment> all = repository.members(projectCode);
        Optional<MemberAssignment> target = all.stream()
                .filter(m -> m.username().equals(username) && m.activeAt(now))
                .findFirst();
        if (target.isEmpty()) {
            throw new MemberOperationException(MemberOperationException.Reason.MEMBER_NOT_FOUND);
        }
        Optional<Project> project = repository.findProject(projectCode);
        if (project.isPresent() && project.get().owner().equals(username)) {
            long activeOwners = all.stream()
                    .filter(m -> m.activeAt(now))
                    .filter(m -> project.get().owner().equals(m.username()))
                    .count();
            if (activeOwners <= 1) {
                throw new MemberOperationException(MemberOperationException.Reason.LAST_OWNER_CANNOT_LEAVE);
            }
        }
        repository.updateMember(new MemberAssignment(projectCode, username,
                target.get().joinedAt(), now));
        memberRoles.onMemberRemoved(projectCode, username);
    }

    /** 在册成员（原型 m01-07 列表）。 */
    public List<MemberAssignment> members(String projectCode) {
        return repository.members(projectCode).stream()
                .filter(m -> m.activeAt(now)).toList();
    }

    /**
     * 全部成员记录（含已退出；2026-12-08 治理批新增）。
     *
     * <p>用途：成员列表页要呈现「加入时间」与「在册／已退出」状态——{@link #members(String)}
     * 只给在册成员（已退出被过滤），拿不到退出事实。此方法为只读全量视图，
     * **不改变**既有 {@code members} 的在册语义（禁影响项目可见性等既有口径）。
     */
    public List<MemberAssignment> allMembers(String projectCode) {
        return List.copyOf(repository.members(projectCode));
    }
}
