package cn.hermitix.pmp.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.access.AuthorizationService.MemberRole;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * QA-29（M02-M01 联动）：MemberWritePort 写入→rolesOf 反查生效（角色授权映射接线验证）。
 */
class MemberWritePortTest {
    private final List<MemberRole> members = new ArrayList<>();

    private AuthorizationService.MemberWritePort port() {
        return new AuthorizationService.MemberWritePort() {
            @Override
            public void addMemberRole(String username, String roleCode, String projectCode) {
                boolean exists = members.stream().anyMatch(m -> m.username().equals(username)
                        && m.roleCode().equals(roleCode) && m.revokedAt() == null
                        && java.util.Objects.equals(m.projectCode(), projectCode));
                if (!exists) {
                    // 种子教训复用：EPOCH 自始有效（写入时刻晚于 service.now 会判「未生效」）
                    members.add(new MemberRole(username, roleCode, Instant.EPOCH, null, projectCode));
                }
            }

            @Override
            public void revokeMemberRole(String username, String roleCode, String projectCode) {
                for (int i = 0; i < members.size(); i++) {
                    MemberRole m = members.get(i);
                    if (m.username().equals(username) && m.roleCode().equals(roleCode)
                            && m.revokedAt() == null
                            && java.util.Objects.equals(m.projectCode(), projectCode)) {
                        // 撤销即刻失效（EPOCH 早于任何 now——at.isBefore(revokedAt)=false）
                        members.set(i, new MemberRole(m.username(), m.roleCode(),
                                m.effectiveAt(), Instant.EPOCH, m.projectCode()));
                    }
                }
            }

            @Override
            public void revokeMemberRolesInProject(String username, String projectCode) {
                for (int i = 0; i < members.size(); i++) {
                    MemberRole m = members.get(i);
                    if (m.username().equals(username) && m.revokedAt() == null
                            && projectCode != null && projectCode.equals(m.projectCode())) {
                        members.set(i, new MemberRole(m.username(), m.roleCode(),
                                m.effectiveAt(), Instant.EPOCH, m.projectCode()));
                    }
                }
            }
        };
    }

    @Test
    @DisplayName("正例：addMemberRole 写入→生效；重复添加幂等；revoke 后失效")
    void writeThenQuery() {
        AuthorizationService.MemberWritePort port = port();
        port.addMemberRole("lisi", "PROJECT_MEMBER", null);
        port.addMemberRole("lisi", "PROJECT_MEMBER", null);  // 幂等
        assertEquals(1, members.size());
        assertTrue(members.get(0).effectiveAt(Instant.now()));
        // 撤销后失效
        port.revokeMemberRole("lisi", "PROJECT_MEMBER", null);
        assertTrue(!members.get(0).effectiveAt(Instant.now()));
    }

    @Test
    @DisplayName("集成冒烟：写入→验权放行→撤销→验权失效（授权链路四步串链）")
    void fullAuthChainSmoke() {
        AuthorizationService.MemberWritePort port = port();
        // 经本地 members 列表构建只读端口（同一真源）
        AuthorizationService.RolePort rolePort = new AuthorizationService.RolePort() {
            @Override
            public List<AuthorizationService.Role> roles() {
                return List.of(new AuthorizationService.Role("qa-lead", "测试组长",
                        AuthorizationService.DataScope.PROJECT, true));
            }

            @Override
            public java.util.Optional<AuthorizationService.Role> find(String code) {
                return roles().stream().filter(r -> r.code().equals(code)).findFirst();
            }
        };
        AuthorizationService.GrantPort grantPort = new AuthorizationService.GrantPort() {
            @Override
            public List<AuthorizationService.RoleGrant> grantsOf(String roleCode) {
                return List.of(new AuthorizationService.RoleGrant("qa-lead", "case:read",
                        AuthorizationService.DataScope.PROJECT, Instant.EPOCH, null));
            }

            @Override
            public List<MemberRole> rolesOf(String username) {
                return List.copyOf(members);
            }

            @Override
            public List<MemberRole> rolesOf(String username, String projectCode) {
                return members.stream().filter(m -> m.username().equals(username)
                        && m.inProject(projectCode)).toList();
            }
        };
        AuthorizationService authz = new AuthorizationService(
                new AuthorizationService.CatalogPort() {
                    @Override
                    public List<AuthorizationService.PermissionPoint> all() {
                        return List.of(new AuthorizationService.PermissionPoint("case:read",
                                "case", "read", "用例", "查看用例"));
                    }
                }, rolePort, grantPort);
        // ① 写入
        port.addMemberRole("wangwu", "qa-lead", null);
        // ② 验权放行
        assertTrue(authz.authorize("wangwu", "case:read").allowed());
        // ③ 撤销
        port.revokeMemberRole("wangwu", "qa-lead", null);
        // ④ 验权失效
        assertFalse(authz.authorize("wangwu", "case:read").allowed());
    }

    @Test
    @DisplayName("正反闭环（真实缺陷修复）：移出成员撤销其在该项目的**实际**分配角色——不再残留权限，且不误撤其他项目")
    void revokeActualAssignedRolesInProject() {
        AuthorizationService.MemberWritePort port = port();
        // 该成员在 P1 被分配 qa-member（非硬编码的 PROJECT_MEMBER）
        port.addMemberRole("lisi", "qa-member", "P1");
        // 同一成员在 P2 另有分配——移出 P1 不应误撤 P2
        port.addMemberRole("lisi", "qa-lead", "P2");
        port.addMemberRole("lisi", "org-admin", null);
        assertEquals(3, members.size());

        // 移出 P1：按项目撤销该成员在 P1 的全部分配角色
        port.revokeMemberRolesInProject("lisi", "P1");

        assertFalse(members.stream()
                .filter(m -> m.username().equals("lisi") && "P1".equals(m.projectCode()))
                .anyMatch(m -> m.effectiveAt(Instant.now())),
                "P1 的分配应全部失效（不残留权限）");
        assertTrue(members.stream()
                .filter(m -> m.username().equals("lisi") && "P2".equals(m.projectCode()))
                .anyMatch(m -> m.effectiveAt(Instant.now())),
                "P2 的分配不受影响（不误撤）");
        assertTrue(members.stream()
                .filter(m -> m.username().equals("lisi") && m.projectCode() == null)
                .anyMatch(m -> m.effectiveAt(Instant.now())),
                "全局分配不受影响（不误撤）");
    }

    @Test
    @DisplayName("正例：项目视图按项目过滤分配（禁跨项目越权可见）")
    void projectViewFiltersOtherProjects() {
        AuthorizationService.MemberWritePort port = port();
        port.addMemberRole("lisi", "qa-member", "P1");
        port.addMemberRole("lisi", "qa-lead", "P2");
        port.addMemberRole("lisi", "org-admin", null);

        AuthorizationService.GrantPort grantPort = new AuthorizationService.GrantPort() {
            @Override
            public List<AuthorizationService.RoleGrant> grantsOf(String roleCode) {
                return List.of();
            }

            @Override
            public List<MemberRole> rolesOf(String username) {
                return List.copyOf(members);
            }

            @Override
            public List<MemberRole> rolesOf(String username, String projectCode) {
                return members.stream().filter(m -> m.username().equals(username)
                        && m.inProject(projectCode)).toList();
            }
        };

        List<MemberRole> inP1 = grantPort.rolesOf("lisi", "P1");
        assertEquals(2, inP1.size(), "P1 视图＝P1 分配＋全局分配");
        assertTrue(inP1.stream().noneMatch(m -> "P2".equals(m.projectCode())),
                "P1 视图不应含 P2 的分配（禁跨项目越权可见）");
    }
}
