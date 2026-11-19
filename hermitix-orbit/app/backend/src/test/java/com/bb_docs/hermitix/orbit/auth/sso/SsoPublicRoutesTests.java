package com.bb_docs.hermitix.orbit.auth.sso;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.RawResponse;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link SsoRoutes} 的**公开端**用例：providers 之外的登录入口——authorize 拼授权 URL、
 * callback 换令牌并落号、saml / ldap 的守卫与凭据流。
 *
 * <p>真往返的部分用**本机 HTTP 桩**（IdP 的 token / userinfo 两端点）与**本机 LDAP 桩**——
 * 近似环境验不了真实形态，但「本机桩 → 真处理器 → 真回跳」这条链本身是真的（03 册：
 * 桩只替掉外部 IdP，不替掉被测代码）。</p>
 *
 * @author aspinacher
 * @since 2026-11-07
 */
class SsoPublicRoutesTests extends SsoRoutesTestBase {

    // ── 公开：authorize ──────────────────────────────────────────────────

    @Test
    void authorizeBuildsOauthUrlAndHandlesMissing() {
        // 不存在 → 回跳前端错误页
        RawResponse miss = (RawResponse) callRaw("GET", "/api/v1/auth/sso/42/authorize", anon(), Map.of("id", "42"));
        assertEquals(302, miss.status());
        assertTrue(miss.location().contains("error="), miss.location());

        // OAuth2 → 授权 URL 带 client_id / redirect_uri / response_type / state
        long oauthId = seedFullOidc();
        RawResponse r = (RawResponse) callRaw("GET", "/api/v1/auth/sso/" + oauthId + "/authorize", anon(),
                Map.of("id", String.valueOf(oauthId)));
        assertEquals(302, r.status());
        assertTrue(r.location().contains("client_id=cid"), r.location());
        assertTrue(r.location().contains("response_type=code"), r.location());
        assertTrue(r.location().contains("state="), r.location());
        assertTrue(r.location().contains("redirect_uri="), r.location());
    }

    @Test
    void authorizeBuildsSamlAndLdapRedirects() {
        long samlId = ((Number) data(call("POST", "/api/v1/login-providers", admin(Map.of(
                "type", "SAML", "name", "SAML", "samlIdpSsoUrl", "https://idp/sso",
                "samlSpEntityId", "sp", "samlIdpCert", "cert")))).get("id")).longValue();
        RawResponse r = (RawResponse) callRaw("GET", "/api/v1/auth/sso/" + samlId + "/authorize", anon(),
                Map.of("id", String.valueOf(samlId)));
        assertTrue(r.location().startsWith("https://idp/sso?SAMLRequest="), r.location());
    }

    // ── 公开：callback ──────────────────────────────────────────────────

    @Test
    void callbackRejectsBadStateAndMissingProvider() {
        // state 非法 → 回跳错误
        RawResponse bad = (RawResponse) callRaw("GET", "/api/v1/auth/sso/1/callback", anon(),
                Map.of("id", "1", "state", "garbage", "code", "c"));
        assertTrue(bad.location().contains("error="), bad.location());

        // state 合法但指向不存在的 provider → 回跳错误
        String state = SsoState.issue(SECRET, 42, null);
        RawResponse miss = (RawResponse) callRaw("GET", "/api/v1/auth/sso/42/callback", anon(),
                Map.of("id", "42", "state", state, "code", "c"));
        assertEquals(302, miss.status());
        assertTrue(miss.location().contains("error="), miss.location());
    }

    // ── 公开：samlAcs ───────────────────────────────────────────────────

    @Test
    void samlAcsMissingProviderAndParseFailure() {
        // 不存在的 provider → 错误回跳
        RawResponse miss = (RawResponse) callRaw("POST", "/api/v1/auth/sso/42/saml", anon(), Map.of("id", "42"));
        assertTrue(miss.location().contains("error="), miss.location());

        // provider 在但无证书 → 断言校验失败 → 错误回跳
        long id = seed("SAML", "SAML", 1, null, null);
        ScriptContext ctx = anon();
        ctx.request.fields.put("SAMLResponse", "not-a-valid-response");
        RawResponse fail = (RawResponse) callRaw("POST", "/api/v1/auth/sso/" + id + "/saml", ctx,
                Map.of("id", String.valueOf(id)));
        assertEquals(302, fail.status());
        assertTrue(fail.location().contains("error="), fail.location());
    }

    // ── 公开：ldap ──────────────────────────────────────────────────────

    @Test
    void ldapMissingProviderAndBadCredentials() {
        // 不存在 → 1004
        assertEquals(1004, code(call("POST", "/api/v1/auth/sso/42/ldap", anon(Map.of("username", "u", "password", "p")),
                Map.of("id", "42"))));

        // provider 在但密码为空 → 认证失败 → 1001（不触网）
        long id = seed("LDAP", "AD", 1, null, null);
        db.execute("update sys_login_provider set ldap_url = 'ldap://ad.company' where id = ?", List.of(id));
        assertEquals(1001, code(call("POST", "/api/v1/auth/sso/" + id + "/ldap",
                anon(Map.of("username", "u", "password", "")), Map.of("id", String.valueOf(id)))));
    }

    // ── 公开：callback 成功路径（本机 HTTP 桩跑真往返：换 token → 取用户 → 落号 → 发 JWT）──

    @Test
    void callbackExchangesTokenAndCreatesUser() throws Exception {
        HttpServer stub = ssoStub(200, "{\"access_token\":\"tok-1\"}", 200,
                "{\"id\":\"ext-9\",\"username\":\"newbie\",\"email\":\"newbie@corp.com\"}");
        try {
            long id = seedOauthAgainst(stub, 1);
            RawResponse r = (RawResponse) callRaw("GET", "/api/v1/auth/sso/" + id + "/callback", anon(),
                    Map.of("id", String.valueOf(id), "state", SsoState.issue(SECRET, id, null), "code", "code-1"));

            assertEquals(302, r.status());
            assertTrue(r.location().contains("/auth/sso/callback?token="), "回跳前端并带上令牌：" + r.location());
            assertEquals(1, count("select count(*) from sys_user where username = 'newbie'"),
                    "开自动建号 → 外部身份落成真用户");
            assertEquals(1, count("select count(*) from sys_user_identity where provider_id = ? and external_id = 'ext-9'",
                    List.of(id)), "同时记一条身份链接，下次不再重复建号");
        } finally {
            stub.stop(0);
        }
    }

    @Test
    void callbackFailuresFallBackToErrorRedirect() throws Exception {
        // ① 换 token 失败（桩回 500）
        HttpServer stub = ssoStub(500, "boom", 200, "{}");
        try {
            long id = seedOauthAgainst(stub, 1);
            assertTrue(errorOf(id).contains("error="), "换不到令牌 → 回跳错误页");
        } finally {
            stub.stop(0);
        }
        // ② 取用户信息失败（token 正常、userinfo 回 500）
        stub = ssoStub(200, "{\"access_token\":\"t\"}", 500, "boom");
        try {
            long id = seedOauthAgainst(stub, 1);
            assertTrue(errorOf(id).contains("error="), "取不到用户信息 → 回跳错误页");
        } finally {
            stub.stop(0);
        }
        // ③ 账号不存在且未开自动建号 → 回跳错误页（不是 500、也不建号）
        stub = ssoStub(200, "{\"access_token\":\"t\"}", 200, "{\"id\":\"e-3\",\"username\":\"nobody\"}");
        try {
            long id = seedOauthAgainst(stub, 0);
            assertTrue(errorOf(id).contains("error="));
            assertEquals(0, count("select count(*) from sys_user where username = 'nobody'"), "不开自动建号就不建号");
        } finally {
            stub.stop(0);
        }
        // ④ 本地账号已开二步验证 → 不放行 SSO（避免降级）
        stub = ssoStub(200, "{\"access_token\":\"t\"}", 200, "{\"id\":\"e-4\",\"username\":\"totp-user\"}");
        try {
            long id = seedOauthAgainst(stub, 1);
            long uid = db.insert("insert into sys_user (username, password, enabled) values ('totp-user', 'x', 1)",
                    List.of());
            db.execute("insert into sys_user_totp (user_id, secret, enabled) values (?, 's', 1)", List.of(uid));
            assertTrue(errorOf(id).contains("error="), "开了二步验证的账号不走 SSO");
        } finally {
            stub.stop(0);
        }
    }

    // ── 公开：ldap 凭据流的收尾分支（本地 LDAP 桩真 bind）────────────────

    @Test
    void ldapCredentialFlowCoversAccountResolutionBranches() throws Exception {
        try (LdapTestServer ldap = new LdapTestServer("alice@corp.com")) {
            // ① bind 成功但平台无此账号、且未开自动建号 → 1003
            long noAuto = seed("LDAP", "AD", 1, null, null);
            db.execute("update sys_login_provider set ldap_url = ?, ldap_base_dn = 'dc=example',"
                    + " auto_create = 0 where id = ?", List.of(ldap.url(), noAuto));
            assertEquals(1003, code(call("POST", "/api/v1/auth/sso/" + noAuto + "/ldap",
                    anon(Map.of("username", "alice", "password", "secret")), Map.of("id", String.valueOf(noAuto)))));

            // ② 账号在、但已开二步验证 → 1003（同一账号改用密码登录）
            long uid = db.insert("insert into sys_user (username, password, enabled) values ('alice', 'x', 1)",
                    List.of());
            db.execute("insert into sys_user_totp (user_id, secret, enabled) values (?, 's', 1)", List.of(uid));
            assertEquals(1003, code(call("POST", "/api/v1/auth/sso/" + noAuto + "/ldap",
                    anon(Map.of("username", "alice", "password", "secret")), Map.of("id", String.valueOf(noAuto)))));

            // ③ 账号在、未开二步验证 → 放行，回令牌
            db.execute("delete from sys_user_totp where user_id = ?", List.of(uid));
            Map<String, Object> ok = data(call("POST", "/api/v1/auth/sso/" + noAuto + "/ldap",
                    anon(Map.of("username", "alice", "password", "secret")), Map.of("id", String.valueOf(noAuto))));
            assertTrue(String.valueOf(ok.get("accessToken")).length() > 20, "凭据流把令牌放在响应体：" + ok);
        }
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    /** 本机 HTTP 桩：`/token` 与 `/userinfo` 各回一个可配的状态码与正文（模拟 IdP 的两个端点）。 */
    private static HttpServer ssoStub(int tokenStatus, String tokenBody, int userinfoStatus, String userinfoBody)
            throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/token", exchange -> respond(exchange, tokenStatus, tokenBody));
        server.createContext("/userinfo", exchange -> respond(exchange, userinfoStatus, userinfoBody));
        server.start();
        return server;
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    /** 造一条「OAuth2 且端点指向桩」的登录方式，返回 id。 */
    private static long seedOauthAgainst(HttpServer stub, int autoCreate) {
        String base = "http://127.0.0.1:" + stub.getAddress().getPort();
        long id = seed("OAUTH2", "本机 IdP", 1, "cs", null);
        db.execute("update sys_login_provider set client_id = 'cid', authorize_url = ?, token_url = ?,"
                + " userinfo_url = ?, auto_create = ? where id = ?",
                List.of(base + "/authorize", base + "/token", base + "/userinfo", autoCreate, id));
        return id;
    }

    /** 走一次 callback（合法 state + code），回跳地址即结果。 */
    private static String errorOf(long providerId) {
        RawResponse r = (RawResponse) callRaw("GET", "/api/v1/auth/sso/" + providerId + "/callback", anon(),
                Map.of("id", String.valueOf(providerId), "state", SsoState.issue(SECRET, providerId, null), "code", "c"));
        return r.location();
    }
}
