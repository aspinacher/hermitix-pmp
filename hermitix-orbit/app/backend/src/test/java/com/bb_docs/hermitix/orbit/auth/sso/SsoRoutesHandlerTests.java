package com.bb_docs.hermitix.orbit.auth.sso;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.router.Router;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link SsoRoutes} 的**管理端**用例：登录方式的增删改查、密钥掩码与「留空保留」、配置自检。
 *
 * <p>把路由注册进真 {@link Router}，按方法 + 路径匹配到处理函数后直接调用（不经过 HTTP），
 * 配真 SQLite + 真 SQL 目录。公开端（providers / authorize / callback / saml / ldap）见
 * {@link SsoPublicRoutesTests}；纯函数（state / 预设 / SAML / 工具）见 {@link SsoTests}。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class SsoRoutesHandlerTests extends SsoRoutesTestBase {

    // ── 管理：listProviders ──────────────────────────────────────────────

    @Test
    void listProvidersRequiresAdminAndMasksSecrets() {
        seed("OAUTH2", "p", 1, "sekret", null);

        // 非管理员 → 拒绝（ErrorCode.FORBIDDEN = 1003）
        ApiException ex = assertThrows(ApiException.class,
                () -> call("GET", "/api/v1/login-providers", nonAdmin()));
        assertEquals(1003, ex.getCode(), "非管理员访问管理端点应被拒");

        Map<String, Object> env = env(call("GET", "/api/v1/login-providers", admin()));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) env.get("data");
        assertEquals(1, rows.size());
        assertEquals("******", rows.get(0).get("clientSecret"), "密钥一律掩码下发");
        assertNull(rows.get(0).get("samlIdpCert"), "空密钥不下发值");
    }

    // ── 管理：createProvider ─────────────────────────────────────────────

    @Test
    void createProviderValidatesAndInserts() {
        // 缺类型 / 名称 → 1001
        assertEquals(1001, code(call("POST", "/api/v1/login-providers", admin(Map.of("name", "只有名称")))));
        assertEquals(1001, code(call("POST", "/api/v1/login-providers", admin(Map.of("type", "OIDC")))));
        assertEquals(1001, code(call("POST", "/api/v1/login-providers",
                admin(Map.of("type", "github", "name", "厂商专属被拒")))));

        // 合法 → 落库并可查
        Map<String, Object> env = env(call("POST", "/api/v1/login-providers",
                admin(Map.of("type", "oidc", "name", "新建 OIDC", "clientId", "cid", "clientSecret", "cs"))));
        long id = ((Number) ((Map<?, ?>) env.get("data")).get("id")).longValue();
        Map<String, Object> row = db.one("select * from sys_login_provider where id = ?", List.of(id));
        assertEquals("OIDC", row.get("type"), "类型归一为大写");
        assertEquals("cs", row.get("client_secret"));
        assertEquals(1, ((Number) row.get("enabled")).intValue(), "默认启用");
    }

    // ── 管理：updateProvider ─────────────────────────────────────────────

    @Test
    void updateProviderNotFoundAndSecretKeep() {
        // 不存在 → 1004
        assertEquals(1004, code(call("PUT", "/api/v1/login-providers/999", admin(Map.of("type", "OIDC", "name", "x")),
                Map.of("id", "999"))));

        long id = ((Number) data(call("POST", "/api/v1/login-providers",
                admin(Map.of("type", "OIDC", "name", "改名前", "clientSecret", "sekret")))).get("id")).longValue();

        // clientSecret 传掩码 → 保留原值
        call("PUT", "/api/v1/login-providers/" + id,
                admin(Map.of("type", "OIDC", "name", "改名后", "clientSecret", "******")), Map.of("id", String.valueOf(id)));
        assertEquals("sekret", secret(id), "掩码=保留原密钥");

        // 传新值 → 覆盖
        call("PUT", "/api/v1/login-providers/" + id,
                admin(Map.of("type", "OIDC", "name", "改名后", "clientSecret", "newsec")), Map.of("id", String.valueOf(id)));
        assertEquals("newsec", secret(id));
        assertEquals("改名后", db.one("select name from sys_login_provider where id = ?", List.of(id)).get("name"));
    }

    @Test
    void updateProviderValidatesRequiredFields() {
        long id = ((Number) data(call("POST", "/api/v1/login-providers",
                admin(Map.of("type", "OIDC", "name", "有名字")))).get("id")).longValue();
        Map<String, String> vars = Map.of("id", String.valueOf(id));

        assertEquals(1001, code(call("PUT", "/api/v1/login-providers/" + id, admin(Map.of("name", "缺类型")), vars)));
        assertEquals(1001, code(call("PUT", "/api/v1/login-providers/" + id, admin(Map.of("type", "OIDC")), vars)));
        assertEquals("有名字", db.one("select name from sys_login_provider where id = ?", List.of(id)).get("name"),
                "校验不过不该改动原行");
    }

    // ── 管理：deleteProvider ─────────────────────────────────────────────

    @Test
    void deleteProviderSoftDeletes() {
        long id = ((Number) data(call("POST", "/api/v1/login-providers",
                admin(Map.of("type", "OIDC", "name", "待删")))).get("id")).longValue();
        call("DELETE", "/api/v1/login-providers/" + id, admin(), Map.of("id", String.valueOf(id)));
        assertNull(db.one("select * from sys_login_provider where id = ? and is_deleted = 0", List.of(id)),
                "软删后不再可见");
    }

    // ── 管理：testProvider ───────────────────────────────────────────────

    @Test
    void testProviderChecksRequiredPerType() {
        // 不存在 → 1004
        assertEquals(1004, code(call("POST", "/api/v1/login-providers/999/test", admin(), Map.of("id", "999"))));

        // OIDC 缺必填项 → ok:false，且缺项被列出
        long oidc = seed("OIDC", "OIDC 不全", 1, null, null);
        Map<String, Object> r1 = data(call("POST", "/api/v1/login-providers/" + oidc + "/test", admin(),
                Map.of("id", String.valueOf(oidc))));
        assertEquals(Boolean.FALSE, r1.get("ok"));
        assertTrue(String.valueOf(r1.get("message")).contains("Client ID"), String.valueOf(r1));

        // OIDC 齐全 → ok:true
        long ok = seedFullOidc();
        assertEquals(Boolean.TRUE, data(call("POST", "/api/v1/login-providers/" + ok + "/test", admin(),
                Map.of("id", String.valueOf(ok)))).get("ok"));

        // SAML 缺证书 → ok:false
        long saml = seed("SAML", "SAML 不全", 1, null, null);
        assertEquals(Boolean.FALSE, data(call("POST", "/api/v1/login-providers/" + saml + "/test", admin(),
                Map.of("id", String.valueOf(saml)))).get("ok"));
    }

    @Test
    void testProviderLdapOkWhenAddressPresent() {
        long ldap = seed("LDAP", "AD", 1, null, null);
        db.execute("update sys_login_provider set ldap_url = 'ldap://ad.company' where id = ?", List.of(ldap));
        assertEquals(Boolean.TRUE, data(call("POST", "/api/v1/login-providers/" + ldap + "/test", admin(),
                Map.of("id", String.valueOf(ldap)))).get("ok"));
    }

    // ── 载荷取值助手：JSON 布尔/数字的两种来路（真 Boolean/Number 与字符串）────

    @Test
    void payloadCoercersCoverBothValueShapes() {
        assertEquals(7, SsoRoutes.intOr(7, 0), "已是数字 → 直取");
        assertEquals(42, SsoRoutes.intOr("42", 0), "字符串数字 → 解析");
        assertEquals(5, SsoRoutes.intOr("x", 5), "解析不了 → 回落");
        assertEquals(5, SsoRoutes.intOr(null, 5), "缺省 → 回落");

        assertEquals(1, SsoRoutes.flag(Boolean.TRUE, false), "真布尔直取");
        assertEquals(1, SsoRoutes.flag("1", false), "字符串 1 亦为真");
        assertEquals(1, SsoRoutes.flag("true", false), "字符串 true 亦为真");
        assertEquals(0, SsoRoutes.flag("0", true), "字符串 0 为假");
        assertEquals(0, SsoRoutes.flag("false", true), "字符串 false 为假");
        assertEquals(0, SsoRoutes.flag(null, false), "缺省取回落");
        assertEquals(1, SsoRoutes.flag("看不懂", true), "认不出 → 取回落");
    }

    // ── 公开：providers ──────────────────────────────────────────────────

    @Test
    void providersListsOnlyEnabledAndPublicFields() {
        seed("OAUTH2", "通用 OAuth2", 1, null, null);
        seed("LDAP", "公司 AD", 1, null, null);
        seed("OIDC", "停用的", 0, null, null);

        Map<String, Object> env = env(call("GET", "/api/v1/auth/providers", anon()));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> list = (List<Map<String, Object>>) env.get("data");
        assertEquals(2, list.size(), "只列已启用：" + list);
        for (Map<String, Object> view : list) {
            assertEquals(4, view.size(), "只给 id/type/name/mode：" + view);
            assertFalse(view.containsKey("clientSecret"), "公开端点不下发密钥：" + view);
        }
        // 列表按 order_index, id 排序：先 OAUTH2（重定向），后 LDAP（凭据）
        assertEquals("REDIRECT", list.get(0).get("mode"));
        assertEquals("CREDENTIAL", list.get(1).get("mode"), "LDAP 走凭据模式");
    }
}
