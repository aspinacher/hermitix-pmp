package cn.hermitix.pmp.org;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.org.OrganizationService.MemberOperationException;
import cn.hermitix.pmp.org.OrganizationService.MemberOperationException.Reason;
import cn.hermitix.pmp.org.OrganizationService.Organization;
import cn.hermitix.pmp.org.OrganizationService.Project;
import cn.hermitix.pmp.org.OrganizationService.ProjectStatus;
import cn.hermitix.pmp.org.OrganizationService.ProjectView;
import cn.hermitix.pmp.org.OrganizationService.Repository;
import cn.hermitix.pmp.org.OrganizationService.Visibility;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * OrganizationService 正反案例（FR-M01「组织项目、成员」＋反例「非成员不见项目」）。
 *
 * <p>反例重点：非成员列表裁剪（且与不存在不可区分）／空间壳 HIDDEN 零字段／重复加入拒／
 * 移出非在册拒（消息禁区分项目不存在）／最后负责人禁退／移出即时失效。
 */
class OrganizationServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final InMemoryRepository repository = new InMemoryRepository();
    private final RecordingMemberRoles memberRoles = new RecordingMemberRoles();
    private OrganizationService service;

    private static final class InMemoryRepository implements Repository {
        private final List<Organization> orgs = new ArrayList<>();
        private final Map<String, Project> projects = new LinkedHashMap<>();
        private final Map<String, List<cn.hermitix.pmp.org.OrganizationService.MemberAssignment>> members = new LinkedHashMap<>();

        @Override
        public List<Organization> organizations() {
            return List.copyOf(orgs);
        }

        @Override
        public List<Project> projects() {
            return List.copyOf(projects.values());
        }

        @Override
        public List<cn.hermitix.pmp.org.OrganizationService.MemberAssignment> members(String projectCode) {
            return List.copyOf(members.getOrDefault(projectCode, List.of()));
        }

        @Override
        public void addOrganization(Organization organization) {
            orgs.add(organization);
        }

        @Override
        public void addProject(Project project) {
            projects.put(project.code(), project);
        }

        @Override
        public void addMember(cn.hermitix.pmp.org.OrganizationService.MemberAssignment assignment) {
            members.computeIfAbsent(assignment.projectCode(), k -> new ArrayList<>()).add(assignment);
        }

        @Override
        public void updateMember(cn.hermitix.pmp.org.OrganizationService.MemberAssignment assignment) {
            List<cn.hermitix.pmp.org.OrganizationService.MemberAssignment> list = members.get(assignment.projectCode());
            if (list == null) {
                return;
            }
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).username().equals(assignment.username()) && list.get(i).activeAt(NOW)) {
                    list.set(i, assignment);
                    return;
                }
            }
        }

        @Override
        public Optional<Project> findProject(String code) {
            return Optional.ofNullable(projects.get(code));
        }
    }

    private static final class RecordingMemberRoles
            implements cn.hermitix.pmp.org.OrganizationService.MemberRolePort {
        private final List<String> added = new ArrayList<>();
        private final List<String> removed = new ArrayList<>();

        @Override
        public void onMemberAdded(String projectCode, String username, String roleCode) {
            added.add(projectCode + "/" + username);
        }

        @Override
        public void onMemberRemoved(String projectCode, String username) {
            removed.add(projectCode + "/" + username);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        repository.addOrganization(new Organization("hop", "合辟平台"));
        service = new OrganizationService(repository, memberRoles, NOW);
        service.createProject("hop", "p1", "智慧园区一期", "zhangqm");
    }

    @Test
    @DisplayName("正例：创建者自动成为负责人且项目对其可见")
    void creatorSeesProject() {
        List<Project> visible = service.projects("zhangqm", null);
        assertEquals(1, visible.size());
        assertEquals("p1", visible.get(0).code());
        assertEquals("zhangqm", visible.get(0).owner());
        assertEquals(1, service.members("p1").size());
    }

    @Test
    @DisplayName("正例：组织维度筛选（orgCode 过滤生效）")
    void orgFilterWorks() throws Exception {
        repository.addOrganization(new Organization("retail", "零售线"));
        service.createProject("retail", "p2", "零售中台改造", "zhangqm");
        assertEquals(2, service.projects("zhangqm", null).size());
        assertEquals(1, service.projects("zhangqm", "retail").size());
        assertEquals("p2", service.projects("zhangqm", "retail").get(0).code());
    }

    @Test
    @DisplayName("反例：非成员不见项目——列表裁剪且与不存在不可区分（FR-M01 反例核心）")
    void nonMemberSeesNothing() {
        List<Project> outsider = service.projects("lisi", null);
        // 条目裁剪：非成员视角结果为空——与「平台无项目」不可区分
        assertTrue(outsider.isEmpty());
        // 不存在项目同样空：两条路径对调用方一致
        assertTrue(service.projects("ghost", "no-such-org").isEmpty());
        assertEquals(outsider.size(), service.projects("ghost", "no-such-org").size());
    }

    @Test
    @DisplayName("反例：空间壳视图对非成员 HIDDEN 且零字段（禁据 HIDDEN 反推存在）")
    void hiddenViewLeaksNothing() {
        ProjectView outsider = service.view("p1", "lisi");
        assertEquals(Visibility.HIDDEN, outsider.visibility());
        assertNull(outsider.project());
        assertTrue(outsider.members().isEmpty());
        // 不存在项目的视图与不可见视图完全同构
        ProjectView missing = service.view("no-such", "lisi");
        assertEquals(outsider.visibility(), missing.visibility());
        assertNull(missing.project());
    }

    @Test
    @DisplayName("正例：成员视图 VISIBLE 带项目与在册成员")
    void memberViewIsVisible() {
        ProjectView view = service.view("p1", "zhangqm");
        assertEquals(Visibility.VISIBLE, view.visibility());
        assertNotNull(view.project());
        assertEquals(1, view.members().size());
    }

    @Test
    @DisplayName("正例：添加成员即时生效（加入即在列表可见）")
    void addMemberTakesEffectImmediately() throws Exception {
        service.addMember("p1", "lisi", "qa-member");
        assertEquals(2, service.members("p1").size());
        assertEquals(1, service.projects("lisi", null).size());
        // 创建者入组先于 lisi（setUp createProject 即触发）——断言尾部追加
        assertTrue(memberRoles.added.contains("p1/lisi"));
        assertEquals("p1/lisi", memberRoles.added.get(memberRoles.added.size() - 1));
    }

    @Test
    @DisplayName("反例：重复加入拒绝（ALREADY_MEMBER）")
    void duplicateMemberRejected() throws Exception {
        service.addMember("p1", "lisi", "qa-member");
        MemberOperationException failure = assertThrows(MemberOperationException.class,
                () -> service.addMember("p1", "lisi", "qa-member"));
        assertEquals(Reason.ALREADY_MEMBER, failure.reason());
    }

    @Test
    @DisplayName("反例：移出非在册成员拒绝且消息禁区分项目不存在（MEMBER_NOT_FOUND）")
    void removeStrangerRejected() {
        MemberOperationException stranger = assertThrows(MemberOperationException.class,
                () -> service.removeMember("p1", "wangwu"));
        MemberOperationException missingProject = assertThrows(MemberOperationException.class,
                () -> service.removeMember("no-such", "wangwu"));
        // 两条路径的拒绝原因一致（ ports 对不存在项目同样查无成员）
        assertEquals(Reason.MEMBER_NOT_FOUND, stranger.reason());
        assertEquals(stranger.reason(), missingProject.reason());
    }

    @Test
    @DisplayName("反例：最后一个负责人不得退出（LAST_OWNER_CANNOT_LEAVE）")
    void lastOwnerCannotLeave() throws Exception {
        MemberOperationException failure = assertThrows(MemberOperationException.class,
                () -> service.removeMember("p1", "zhangqm"));
        assertEquals(Reason.LAST_OWNER_CANNOT_LEAVE, failure.reason());
    }

    @Test
    @DisplayName("正反闭环：移出即时失效（离组成员立刻不见项目）")
    void removalTakesEffectImmediately() throws Exception {
        service.addMember("p1", "lisi", "qa-member");
        assertTrue(service.projects("lisi", null).size() == 1);
        service.removeMember("p1", "lisi");
        assertTrue(service.projects("lisi", null).isEmpty());
        assertEquals(1, service.members("p1").size());
        assertEquals(List.of("p1/lisi"), memberRoles.removed);
    }

    @Test
    @DisplayName("反例：组织不存在时创建项目拒绝（ORG_NOT_FOUND）")
    void createUnderUnknownOrgRejected() {
        MemberOperationException failure = assertThrows(MemberOperationException.class,
                () -> service.createProject("no-such", "p9", "x", "zhangqm"));
        assertEquals(Reason.ORG_NOT_FOUND, failure.reason());
    }
}
