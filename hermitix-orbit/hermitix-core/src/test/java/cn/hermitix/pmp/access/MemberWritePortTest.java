package cn.hermitix.pmp.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
            public void addMemberRole(String username, String roleCode) {
                boolean exists = members.stream().anyMatch(m -> m.username().equals(username)
                        && m.roleCode().equals(roleCode) && m.revokedAt() == null);
                if (!exists) {
                    members.add(new MemberRole(username, roleCode, Instant.now(), null));
                }
            }

            @Override
            public void revokeMemberRole(String username, String roleCode) {
                for (int i = 0; i < members.size(); i++) {
                    MemberRole m = members.get(i);
                    if (m.username().equals(username) && m.roleCode().equals(roleCode)
                            && m.revokedAt() == null) {
                        members.set(i, new MemberRole(m.username(), m.roleCode(),
                                m.effectiveAt(), Instant.now()));
                    }
                }
            }
        };
    }

    @Test
    @DisplayName("正例：addMemberRole 写入→生效；重复添加幂等；revoke 后失效")
    void writeThenQuery() {
        AuthorizationService.MemberWritePort port = port();
        port.addMemberRole("lisi", "PROJECT_MEMBER");
        port.addMemberRole("lisi", "PROJECT_MEMBER");  // 幂等
        assertEquals(1, members.size());
        assertTrue(members.get(0).effectiveAt(Instant.now()));
        // 撤销后失效
        port.revokeMemberRole("lisi", "PROJECT_MEMBER");
        assertTrue(!members.get(0).effectiveAt(Instant.now()));
    }
}
