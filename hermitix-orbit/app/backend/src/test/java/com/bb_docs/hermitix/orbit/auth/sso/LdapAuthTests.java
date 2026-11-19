package com.bb_docs.hermitix.orbit.auth.sso;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * LDAP 登录的**真链路**：对着**假 LDAP 服务器**（{@link LdapTestServer}）做一次 JNDI bind，
 * 再在 baseDn 下搜邮箱——覆盖 {@link LdapAuth} 的成功路径与各类前置校验。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
class LdapAuthTests {

    @Test
    void bindAndLookupEmailAgainstStub() throws Exception {
        try (LdapTestServer server = new LdapTestServer("alice@corp.com")) {
            // DN 模板 `{0}` 替换
            Map<String, Object> identity = LdapAuth.authenticate(server.url(), "uid={0},dc=example",
                    "dc=example", "uid", "mail", "alice", "secret");
            assertNotNull(identity, "bind 成功应返回身份");
            assertEquals("alice", identity.get("username"));
            assertEquals("alice@corp.com", identity.get("email"));

            // 无 {0}：回落 `uid=alice,dc=example`，同样 bind 成功
            assertNotNull(LdapAuth.authenticate(server.url(), null, "dc=example", "uid", "mail", "alice", "secret"));
            // 无 baseDn：bind 成功但跳过搜邮箱（email 为 null）
            Map<String, Object> noBase = LdapAuth.authenticate(server.url(), null, null, "uid", "mail", "alice", "p");
            assertNotNull(noBase);
            assertNull(noBase.get("email"));

            // 前置校验：空地址 / 空用户名 / 空口令 → null
            assertNull(LdapAuth.authenticate("", null, "dc=x", "uid", "mail", "alice", "p"));
            assertNull(LdapAuth.authenticate(server.url(), null, "dc=x", "uid", "mail", "", "p"));
            assertNull(LdapAuth.authenticate(server.url(), null, "dc=x", "uid", "mail", "alice", ""));
        }
        // 连不上 → null（不抛）
        assertNull(LdapAuth.authenticate("ldap://127.0.0.1:1", null, "dc=x", "uid", "mail", "alice", "p"));
    }
}
