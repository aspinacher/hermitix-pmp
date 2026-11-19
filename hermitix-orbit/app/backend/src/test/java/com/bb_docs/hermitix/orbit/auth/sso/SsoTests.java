package com.bb_docs.hermitix.orbit.auth.sso;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 登录方式（SSO）的**纯函数**单测：state 签名、预设映射、SAML 授权 URL、解析、SsoRoutes 工具。 */
class SsoTests {

    private static final String SECRET = "0123456789abcdef0123456789abcdef";

    // ── SsoState（无状态 HMAC）────────────────────────────────────────────

    @Test
    void stateRoundTripAndTamper() {
        String state = SsoState.issue(SECRET, 42, "/board");
        SsoState.Parsed parsed = SsoState.verify(SECRET, state);
        assertNotNull(parsed);
        assertEquals(42, parsed.providerId());
        assertEquals("/board", parsed.next());

        // 换个密钥 / 改一个字符 → 签名不过
        assertNull(SsoState.verify("another-secret-000000000000000000", state));
        // 改**最后一个字符**：要真的改成**不同**的字符（否则签名末位本就是它，属同串、会偶发误过）
        char last = state.charAt(state.length() - 1);
        assertNull(SsoState.verify(SECRET, state.substring(0, state.length() - 1) + (last == '0' ? '1' : '0')));
        assertNull(SsoState.verify(SECRET, "garbage"));
        assertNull(SsoState.verify(SECRET, null));

        // next 为空时解析成 null
        assertEquals(null, SsoState.verify(SECRET, SsoState.issue(SECRET, 7, null)).next());
    }

    // ── OAuthPresets ─────────────────────────────────────────────────────

    @Test
    void presetsAndRedirectType() {
        // S-130：厂商专属预设已移除——未知 / 已移除的 type 一律回落**通用**（端点为空的 OIDC）
        assertEquals("", OAuthPresets.of("github").authorizeUrl());
        assertEquals("sub", OAuthPresets.of("nope").idField());
        assertTrue(OAuthPresets.isRedirectType("OIDC"));
        assertTrue(OAuthPresets.isRedirectType("SAML"));
        assertFalse(OAuthPresets.isRedirectType("LDAP"));
    }

    // ── SamlSp ───────────────────────────────────────────────────────────

    @Test
    void samlAuthorizeUrlAndGuards() {
        String url = SamlSp.authorizeUrl("https://idp.example.com/sso", "sp-entity", "https://sp/acs", "st-123");
        assertTrue(url.startsWith("https://idp.example.com/sso?SAMLRequest="));
        assertTrue(url.contains("RelayState=st-123"));
        // 已有查询串时用 & 追加
        assertTrue(SamlSp.authorizeUrl("https://idp/sso?x=1", "sp", "https://sp/acs", null).contains("?x=1&SAMLRequest="));
        // 缺证书 / 缺响应 → 不解析
        assertNull(SamlSp.parseResponse(null, "cert", "sp"));
        assertNull(SamlSp.parseResponse("abc", null, "sp"));
    }

    // ── OAuthClient.parse ────────────────────────────────────────────────

    @Test
    void parseJsonAndForm() {
        assertEquals("t", OAuthClient.parse("{\"access_token\":\"t\"}").get("access_token"));
        Map<String, Object> form = OAuthClient.parse("access_token=abc&scope=read");
        assertEquals("abc", form.get("access_token"));
        assertEquals("read", form.get("scope"));
        assertTrue(OAuthClient.parse("").isEmpty());
        assertTrue(OAuthClient.parse(null).isEmpty());
    }

    // ── SsoRoutes 工具 ───────────────────────────────────────────────────

    @Test
    void ssoRoutesHelpers() {
        // 类型白名单 / 归一——只留通用协议（S-130），厂商专属被拒
        assertEquals("OIDC", SsoRoutes.typeOf("oidc"));
        assertNull(SsoRoutes.typeOf("github"));
        assertNull(SsoRoutes.typeOf("not-a-type"));
        assertNull(SsoRoutes.typeOf(null));
        assertEquals("GITHUB", SsoRoutes.type(Map.of("type", "github")));
        assertEquals("", SsoRoutes.type(Map.of()));

        // 自动建号开关
        assertTrue(SsoRoutes.autoCreate(Map.of()));
        assertFalse(SsoRoutes.autoCreate(Map.of("auto_create", "0")));
        assertTrue(SsoRoutes.autoCreate(Map.of("auto_create", 1)));

        // 字符串 / 数字 / 开关
        assertEquals("x", SsoRoutes.str("  x "));
        assertNull(SsoRoutes.str("  "));
        assertNull(SsoRoutes.str(null));
        assertEquals(7, SsoRoutes.intOr("7", 0));
        assertEquals(0, SsoRoutes.intOr("x", 0));
        assertEquals(3, SsoRoutes.intOr(null, 3));
        assertEquals(1, SsoRoutes.flag(true, false));
        assertEquals(0, SsoRoutes.flag("false", true));
        assertEquals(1, SsoRoutes.flag(null, true));
        assertEquals(0, SsoRoutes.flag(null, false));

        // 密钥：掩码 / 原样 / 留空保留
        assertNull(SsoRoutes.maskSecret(null));
        assertEquals("******", SsoRoutes.maskSecret("secret"));
        assertEquals("secret", SsoRoutes.rawSecret(" secret "));
        assertNull(SsoRoutes.rawSecret("******"));
        assertEquals("old", SsoRoutes.keepSecret("******", "old"));
        assertEquals("old", SsoRoutes.keepSecret("", "old"));
        assertEquals("new", SsoRoutes.keepSecret("new", "old"));
        assertNull(SsoRoutes.keepSecret(null, null));

        // first / enc
        assertEquals("fb", SsoRoutes.first("", "fb"));
        assertEquals("x", SsoRoutes.first("x", "fb"));
        assertEquals("a+b", SsoRoutes.enc("a b"));

        // 汇总校验用一个完整 provider 行（顺带覆盖 Map 取值路径）
        Map<String, Object> provider = new LinkedHashMap<>();
        provider.put("type", "saml");
        provider.put("saml_idp_sso_url", "https://idp/sso");
        provider.put("saml_sp_entity_id", "sp");
        assertEquals("SAML", SsoRoutes.type(provider));
    }
}
