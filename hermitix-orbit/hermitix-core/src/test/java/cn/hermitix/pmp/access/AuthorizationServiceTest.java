package cn.hermitix.pmp.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.access.AuthorizationService.AccessDeniedException;
import cn.hermitix.pmp.access.AuthorizationService.CatalogPort;
import cn.hermitix.pmp.access.AuthorizationService.DataScope;
import cn.hermitix.pmp.access.AuthorizationService.Decision;
import cn.hermitix.pmp.access.AuthorizationService.EffectivePermission;
import cn.hermitix.pmp.access.AuthorizationService.GrantPort;
import cn.hermitix.pmp.access.AuthorizationService.MemberRole;
import cn.hermitix.pmp.access.AuthorizationService.PermissionPoint;
import cn.hermitix.pmp.access.AuthorizationService.Role;
import cn.hermitix.pmp.access.AuthorizationService.RoleGrant;
import cn.hermitix.pmp.access.AuthorizationService.RolePort;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * AuthorizationService 正反案例（FR-M02 四条验收点逐条机器化）。
 *
 * <p>反例重点：无权限显式拒绝＋拒绝不泄露存在性（Decision 不带 scope/reason，
 * AccessDeniedException 消息统一）；目录-自证一致性；批准时效与撤销时效。
 */
class AuthorizationServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final InMemoryFixture fixture = new InMemoryFixture();
    private AuthorizationService service;

    private static final class InMemoryFixture implements CatalogPort, RolePort, GrantPort {
        private final List<PermissionPoint> points = new ArrayList<>();
        private final List<Role> roles = new ArrayList<>();
        private final List<RoleGrant> grants = new ArrayList<>();
        private final List<MemberRole> members = new ArrayList<>();

        @Override
        public List<PermissionPoint> all() {
            return List.copyOf(points);
        }

        @Override
        public List<Role> roles() {
            return List.copyOf(roles);
        }

        @Override
        public Optional<Role> find(String code) {
            return roles.stream().filter(r -> r.code().equals(code)).findFirst();
        }

        @Override
        public List<RoleGrant> grantsOf(String roleCode) {
            return grants.stream().filter(g -> g.roleCode().equals(roleCode)).toList();
        }

        @Override
        public List<MemberRole> rolesOf(String username) {
            return members.stream().filter(m -> m.username().equals(username)).toList();
        }

        @Override
        public List<MemberRole> rolesOf(String username, String projectCode) {
            return members.stream().filter(m -> m.username().equals(username)
                    && m.inProject(projectCode)).toList();
        }
    }

    @BeforeEach
    void setUp() {
        fixture.points.add(new PermissionPoint("case:read", "case", "read", "用例", "查看用例"));
        fixture.points.add(new PermissionPoint("case:write", "case", "write", "用例", "维护用例"));
        fixture.points.add(new PermissionPoint("report:export", "report", "export", "报告", "导出报告"));
        fixture.points.add(new PermissionPoint("org:manage", "org", "manage", "组织", "组织管理"));
        fixture.roles.add(new Role("qa-lead", "测试组长", DataScope.PROJECT, true));
        fixture.roles.add(new Role("org-admin", "组织管理员", DataScope.ORG, true));
        fixture.roles.add(new Role("legacy", "历史角色", DataScope.PROJECT, false));
        fixture.grants.add(new RoleGrant("qa-lead", "case:read", DataScope.PROJECT, NOW.minusSeconds(86400), null));
        fixture.grants.add(new RoleGrant("qa-lead", "case:write", DataScope.PROJECT, NOW.minusSeconds(3600), null));
        fixture.grants.add(new RoleGrant("org-admin", "org:manage", DataScope.ORG, NOW.minusSeconds(86400), null));
        fixture.grants.add(new RoleGrant("legacy", "case:read", DataScope.PROJECT, NOW.minusSeconds(86400), null));
        fixture.members.add(new MemberRole("zhangqm", "qa-lead", NOW.minusSeconds(86400), null));
        fixture.members.add(new MemberRole("lisi", "org-admin", NOW.minusSeconds(86400), null));
        fixture.members.add(new MemberRole("wangwu", "legacy", NOW.minusSeconds(86400), null));
        service = new AuthorizationService(fixture, fixture, fixture, NOW);
    }

    @Test
    @DisplayName("正例：目录全量只读＋按模块分组可用")
    void catalogIsReadableAndGroupable() {
        List<PermissionPoint> all = service.catalog();
        assertEquals(4, all.size());
        long caseModule = all.stream().filter(p -> p.module().equals("case")).count();
        assertEquals(2, caseModule);
    }

    @Test
    @DisplayName("正例：目录检索按编码/动作/模块/说明命中")
    void searchHitsMultipleFields() {
        assertEquals(1, service.search("export").size());
        assertEquals(2, service.search("case").size());
        assertEquals(1, service.search("组织").size());
    }

    @Test
    @DisplayName("反例：检索无命中返回空列表（禁抛异常）")
    void searchMissReturnsEmpty() {
        assertTrue(service.search("no-such-keyword").isEmpty());
        assertTrue(service.search("").size() == 4);
    }

    @Test
    @DisplayName("正例：我的权限自证视图与目录一致（FR-M02 验收点①）")
    void effectivePermissionsConsistentWithCatalog() {
        List<EffectivePermission> effective = service.effectivePermissions("zhangqm");
        assertEquals(2, effective.size());
        assertTrue(service.consistentWithCatalog("zhangqm"));
        assertTrue(service.effectivePermissions("ghost-user").isEmpty());
        assertTrue(service.consistentWithCatalog("ghost-user"));
    }

    @Test
    @DisplayName("正例：已授权权限点判定放行并带数据范围")
    void authorizeGrantedPermission() {
        Decision decision = service.authorize("zhangqm", "case:read");
        assertTrue(decision.allowed());
        assertEquals(DataScope.PROJECT, decision.scope());
    }

    @Test
    @DisplayName("正例：跨用户授权各得其所（zhangqm 用例域/lisi 组织域）")
    void authorizeIsPerUser() {
        assertTrue(service.authorize("zhangqm", "case:read").allowed());
        assertFalse(service.authorize("zhangqm", "org:manage").allowed());
        assertTrue(service.authorize("lisi", "org:manage").allowed());
        assertFalse(service.authorize("lisi", "case:read").allowed());
    }

    @Test
    @DisplayName("反例：无权限判定拒绝且 Decision 不带 scope/reason（禁推断存在性）")
    void deniedDecisionLeaksNothing() {
        Decision missingPoint = service.authorize("zhangqm", "no:such");
        Decision noGrant = service.authorize("zhangqm", "report:export");
        assertFalse(missingPoint.allowed());
        assertFalse(noGrant.allowed());
        // 两条拒绝路径的可见状态完全一致——调用方无法区分「权限点不存在」与「未授权」
        assertEquals(missingPoint.allowed(), noGrant.allowed());
        assertEquals(missingPoint.scope(), noGrant.scope());
        assertEquals(missingPoint.reason(), noGrant.reason());
    }

    @Test
    @DisplayName("反例：authorizeOrThrow 抛统一消息（接口/导出四方拒绝统一路径）")
    void authorizeOrThrowUnifiedMessage() {
        AccessDeniedException failure = assertThrows(AccessDeniedException.class,
                () -> service.authorizeOrThrow("zhangqm", "report:export"));
        assertEquals("无权限执行该操作", failure.getMessage());
        AccessDeniedException unknown = assertThrows(AccessDeniedException.class,
                () -> service.authorizeOrThrow("zhangqm", "no:such"));
        assertEquals(failure.getMessage(), unknown.getMessage());
    }

    @Test
    @DisplayName("正例：数据范围并集——多角色同权限点取最广范围（禁窄角色掩蔽宽授权）")
    void widestScopeWins() {
        // zhangqm 追加组织级 case:read（原项目级）；生效权限范围应为 ORG（更广）
        fixture.grants.add(new RoleGrant("qa-lead", "case:read", DataScope.ORG, NOW.minusSeconds(60), null));
        Decision decision = service.authorize("zhangqm", "case:read");
        assertEquals(DataScope.ORG, decision.scope());
    }

    @Test
    @DisplayName("反例：批准时效未到不生效（授权变更按批准时效生效，FR-M02 验收点②）")
    void grantNotYetApprovedIsIneffective() {
        // qa-lead 追加 report:export 但 effectiveAt 在未来（未到批准时效）
        fixture.grants.add(new RoleGrant("qa-lead", "report:export", DataScope.PROJECT, NOW.plusSeconds(3600), null));
        Decision early = service.authorize("zhangqm", "report:export");
        assertFalse(early.allowed());
        // 时效到达后放行
        AuthorizationService later = new AuthorizationService(fixture, fixture, fixture, NOW.plusSeconds(3601));
        assertTrue(later.authorize("zhangqm", "report:export").allowed());
    }

    @Test
    @DisplayName("反例：撤销即时失效（revokedAt 后同一授权不再放行）")
    void revokedGrantIsIneffective() {
        fixture.grants.set(0, new RoleGrant("qa-lead", "case:read", DataScope.PROJECT, NOW.minusSeconds(86400), NOW.minusSeconds(60)));
        assertFalse(service.authorize("zhangqm", "case:read").allowed());
        // 撤销前时刻仍放行（时效切片语义）
        AuthorizationService beforeRevoke = new AuthorizationService(fixture, fixture, fixture, NOW.minusSeconds(120));
        assertTrue(beforeRevoke.authorize("zhangqm", "case:read").allowed());
    }

    @Test
    @DisplayName("反例：停用角色的授权不生效（角色 enabled=false 全线失效）")
    void disabledRoleIsIneffective() {
        assertTrue(service.effectivePermissions("wangwu").isEmpty());
        assertFalse(service.authorize("wangwu", "case:read").allowed());
    }

    @Test
    @DisplayName("反例：成员归属撤销后其角色授权不再计入")
    void revokedMembershipDropsGrants() {
        fixture.members.set(0, new MemberRole("zhangqm", "qa-lead", NOW.minusSeconds(86400), NOW.minusSeconds(60)));
        assertTrue(service.effectivePermissions("zhangqm").isEmpty());
        assertFalse(service.authorize("zhangqm", "case:write").allowed());
    }

    @Test
    @DisplayName("反例：目录中不存在的授权点不进自证视图（目录真源归一）")
    void grantOnUnknownPointIsInvisible() {
        fixture.grants.add(new RoleGrant("qa-lead", "ghost:read", DataScope.PROJECT, NOW.minusSeconds(3600), null));
        assertEquals(2, service.effectivePermissions("zhangqm").size());
        assertTrue(service.effectivePermissions("zhangqm").stream()
                .noneMatch(e -> e.permissionCode().equals("ghost:read")));
    }

    @Test
    @DisplayName("正反闭环（跨项目越权修复）：项目级角色只在**本项目**生效；无项目上下文不生效（fail-closed）")
    void projectScopedRoleDoesNotLeakAcrossProjects() {
        // 该账号**无全局分配**，仅在 P2 有 qa-lead（项目级）
        fixture.members.add(new MemberRole("crossuser", "qa-lead", NOW.minusSeconds(86400), null, "P2"));

        // 反例核心①：在 P1 判定不得放行（禁跨项目越权）
        assertFalse(service.authorize("crossuser", "case:read", "P1").allowed(),
                "P2 的角色不得在 P1 生效（禁跨项目越权）");
        // 正例：在 P2 判定仍放行
        assertTrue(service.authorize("crossuser", "case:read", "P2").allowed(),
                "P2 的角色在 P2 应生效");
        // 反例核心②：无项目上下文时项目级角色**不生效**（fail-closed，无法确认适用项目）
        assertFalse(service.authorize("crossuser", "case:read").allowed(),
                "无项目上下文时项目级角色不得放行（fail-closed）");
        // 全量自证视图仍含该项目分配（展示口径与判定口径分离）
        assertTrue(service.effectivePermissions("crossuser").stream()
                .anyMatch(e -> e.permissionCode().equals("case:read")),
                "全量自证视图应含该项目分配");
        // 项目视图只含该项目＋全局分配（禁跨项目可见）
        assertTrue(service.effectivePermissions("crossuser", "P1").isEmpty(),
                "P1 视图不应含 P2 的分配");
    }

    @Test
    @DisplayName("正例：全局角色在任意项目均生效（平台级授权不被项目维度误伤）")
    void globalRoleAppliesToAnyProject() {
        // lisi 的 org-admin 为全局角色（projectCode=null）
        assertTrue(service.authorize("lisi", "org:manage", "P1").allowed(),
                "全局角色在 P1 应生效");
        assertTrue(service.authorize("lisi", "org:manage").allowed(),
                "全局角色无项目上下文也应生效");
    }
}
