package com.bb_docs.hermitix.orbit.auth.sso;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.web.Requests;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.security.JwtService;
import com.bb_docs.hermitix.orbit.spi.RawResponse;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * **登录方式（SSO）**路由（属**平台内核**）：OAuth2/OIDC（含预设）+ LDAP/AD + SAML 2.0。
 *
 * <p>公开接口（`router.addPublic`）：登录页取已启用的登录方式、发起授权跳转、接收回调；管理接口
 * （`router.add` + `requireAdmin`）：登录方式的增删改查（与「基础配置」写入同口径，**平台管理员**）。
 *
 * <p>用户映射与令牌铸造见 {@link SsoUserService} 与 {@link JwtService}；密钥读取时**掩码**、
 * 写「留空=保留」，只读接口不下发任何密钥。</p>
 */
public class SsoRoutes {

    // 登录方式类型：**只保留通用协议**（S-130）——厂商专属（GitHub / 企微 / 钉钉 / 飞书…）
    // 不再单列；需要时用「通用 OAuth2 / OIDC」自行填端点。
    private static final Set<String> TYPES = Set.of("OAUTH2", "OIDC", "LDAP", "SAML");
    private static final String MASK = "******";

    private final JwtService jwt;
    private final PlatformConfig config;
    private final com.bb_docs.hermitix.orbit.data.LoginProviderStore providers;

    public SsoRoutes(JwtService jwt, PlatformConfig config,
                         com.bb_docs.hermitix.orbit.data.LoginProviderStore providers) {
        this.providers = providers;
        this.jwt = jwt;
        this.config = config;
    }

    public void register(Router router) {
        // 公开：登录页 / 授权跳转 / 回调
        router.addPublic("GET", "/api/v1/auth/providers", this::providers);
        router.addPublic("GET", "/api/v1/auth/sso/{id}/authorize", this::authorize);
        router.addPublic("GET", "/api/v1/auth/sso/{id}/callback", this::callback);
        router.addPublic("POST", "/api/v1/auth/sso/{id}/saml", this::samlAcs);
        router.addPublic("POST", "/api/v1/auth/sso/{id}/ldap", this::ldap);
        // 管理：平台管理员维护登录方式
        router.add("GET", "/api/v1/login-providers", this::listProviders);
        router.add("POST", "/api/v1/login-providers", this::createProvider);
        router.add("PUT", "/api/v1/login-providers/{id}", this::updateProvider);
        router.add("DELETE", "/api/v1/login-providers/{id}", this::deleteProvider);
        router.add("POST", "/api/v1/login-providers/{id}/test", this::testProvider);
    }

    // ── 公开 ──────────────────────────────────────────────────────────────

    /** 已启用的登录方式（登录页按钮用）：**只给 id/type/name/mode**，不含任何密钥。 */
    private Object providers(ScriptContext ctx) {
        List<Map<String, Object>> rows = providers.enabled();
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> view = new LinkedHashMap<>();
            view.put("id", row.get("id"));
            view.put("type", row.get("type"));
            view.put("name", row.get("name"));
            view.put("mode", "LDAP".equalsIgnoreCase(String.valueOf(row.get("type"))) ? "CREDENTIAL" : "REDIRECT");
            result.add(view);
        }
        return ctx.ok(result);
    }

    /** 发起登录：302 跳到 IdP 的授权页（OAuth / SAML）。 */
    private Object authorize(ScriptContext ctx) {
        long id = ctx.pathId();
        Map<String, Object> provider = loadEnabled(ctx, id);
        if (provider == null) {
            return redirectError(ctx, "登录方式不存在或未启用");
        }
        String state = SsoState.issue(config.jwtSecret, id, null);
        String type = type(provider);
        String url = "SAML".equals(type)
                ? SamlSp.authorizeUrl(str(provider.get("saml_idp_sso_url")), str(provider.get("saml_sp_entity_id")),
                        baseUrl(ctx) + "/api/v1/auth/sso/" + id + "/saml", state)
                : oauthAuthorizeUrl(ctx, id, provider, state);
        return RawResponse.redirect(url);
    }

    /** OAuth 回调：code → token → userinfo → 用户 → JWT → 回跳前端。 */
    private Object callback(ScriptContext ctx) {
        long id = ctx.pathId();
        SsoState.Parsed parsed = SsoState.verify(config.jwtSecret, ctx.request.param("state"));
        if (parsed == null || parsed.providerId() != id) {
            return redirectError(ctx, "state 校验失败，请重试");
        }
        Map<String, Object> provider = loadEnabled(ctx, id);
        if (provider == null) {
            return redirectError(ctx, "登录方式不存在或未启用");
        }
        String token = OAuthClient.exchangeCode(
                str(provider.get("token_url")), str(provider.get("client_id")), str(provider.get("client_secret")),
                ctx.request.param("code"), baseUrl(ctx) + "/api/v1/auth/sso/" + id + "/callback");
        if (token == null) {
            return redirectError(ctx, "换取访问令牌失败（检查 clientId / clientSecret / 回调地址）");
        }
        Map<String, Object> userinfo = OAuthClient.userinfo(str(provider.get("userinfo_url")), token);
        if (userinfo == null) {
            return redirectError(ctx, "获取用户信息失败");
        }
        OAuthPresets.Preset preset = OAuthPresets.of(type(provider));
        return issueAndRedirect(ctx, id, provider,
                str(userinfo.get(preset.idField())), str(userinfo.get(preset.usernameField())),
                str(userinfo.get(preset.emailField())));
    }

    /** SAML ACS：校验断言 → 用户 → JWT → 回跳前端。 */
    private Object samlAcs(ScriptContext ctx) {
        long id = ctx.pathId();
        Map<String, Object> provider = loadEnabled(ctx, id);
        if (provider == null) {
            return redirectError(ctx, "登录方式不存在或未启用");
        }
        Map<String, Object> identity = SamlSp.parseResponse(
                ctx.request.field("SAMLResponse"), str(provider.get("saml_idp_cert")),
                str(provider.get("saml_sp_entity_id")));
        if (identity == null) {
            return redirectError(ctx, "SAML 断言校验失败（检查 IdP 证书 / Audience / 有效期）");
        }
        return issueAndRedirect(ctx, id, provider,
                str(identity.get("externalId")), str(identity.get("username")), str(identity.get("email")));
    }

    /** LDAP 登录：bind 校验 → 用户 → JWT（走 XHR，令牌放在响应体）。 */
    private Object ldap(ScriptContext ctx) {
        long id = ctx.pathId();
        Map<String, Object> provider = loadEnabled(ctx, id);
        if (provider == null) {
            return ctx.error(1004, "登录方式不存在或未启用");
        }
        Map<String, Object> body = ctx.request.body();
        String username = str(body.get("username"));
        Map<String, Object> identity = LdapAuth.authenticate(
                str(provider.get("ldap_url")), str(provider.get("ldap_user_dn_pattern")),
                str(provider.get("ldap_base_dn")), str(provider.get("ldap_attr_username")),
                str(provider.get("ldap_attr_email")), username, str(body.get("password")));
        if (identity == null) {
            return ctx.error(1001, "账号或密码错误");
        }
        SsoUserService.Resolved resolved = SsoUserService.resolve(
                ctx, id, username, username, str(identity.get("email")), autoCreate(provider));
        if (resolved == null) {
            return ctx.error(1003, "该账号在平台不存在，且未开启自动建号");
        }
        if (SsoUserService.totpEnabled(ctx, resolved.userId())) {
            return ctx.error(1003, "该账号已开启二步验证，请用密码登录");
        }
        return ctx.ok(tokenPayload(resolved.userId(), resolved.username()));
    }

    // ── 管理（平台管理员）────────────────────────────────────────────────

    private Object listProviders(ScriptContext ctx) {
        ctx.requireAdmin();
        List<Map<String, Object>> rows = providers.all();
        for (Map<String, Object> row : rows) {
            row.put("clientSecret", maskSecret(row.get("clientSecret")));
            row.put("samlIdpCert", maskSecret(row.get("samlIdpCert")));
        }
        return ctx.ok(rows);
    }

    private Object createProvider(ScriptContext ctx) {
        ctx.requireAdmin();
        Map<String, Object> body = ctx.request.body();
        String type = typeOf(body.get("type"));
        String name = str(body.get("name"));
        if (type == null || name == null) {
            return ctx.error(1001, "请选择登录方式类型并填写名称");
        }
        String now = ctx.now();
        var row = new com.bb_docs.hermitix.orbit.store.LoginProviderInsert();
        row.setType(type);
        row.setName(name);
        row.setEnabled(flag(body.get("enabled"), true));
        row.setOrderIndex(intOr(body.get("orderIndex"), 0));
        row.setClientId(str(body.get("clientId")));
        row.setClientSecret(rawSecret(body.get("clientSecret")));
        row.setAuthorizeUrl(str(body.get("authorizeUrl")));
        row.setTokenUrl(str(body.get("tokenUrl")));
        row.setUserinfoUrl(str(body.get("userinfoUrl")));
        row.setScopes(str(body.get("scopes")));
        row.setLdapUrl(str(body.get("ldapUrl")));
        row.setLdapBaseDn(str(body.get("ldapBaseDn")));
        row.setLdapUserDnPattern(str(body.get("ldapUserDnPattern")));
        row.setLdapAttrUsername(str(body.get("ldapAttrUsername")));
        row.setLdapAttrEmail(str(body.get("ldapAttrEmail")));
        row.setSamlIdpSsoUrl(str(body.get("samlIdpSsoUrl")));
        row.setSamlIdpCert(rawSecret(body.get("samlIdpCert")));
        row.setSamlSpEntityId(str(body.get("samlSpEntityId")));
        row.setAutoCreate(flag(body.get("autoCreate"), true));
        row.setCreateTime(now);
        row.setUpdateTime(now);
        long id = providers.insert(row);
        return ctx.ok(Map.of("id", id));
    }

    private Object updateProvider(ScriptContext ctx) {
        ctx.requireAdmin();
        long id = ctx.pathId();
        Map<String, Object> existing = providers.secretsById(id);
        if (existing == null) {
            return ctx.error(1004, "登录方式不存在");
        }
        Map<String, Object> body = ctx.request.body();
        String type = typeOf(body.get("type"));
        String name = str(body.get("name"));
        if (type == null || name == null) {
            return ctx.error(1001, "请选择登录方式类型并填写名称");
        }
        providers.update(type, name, flag(body.get("enabled"), true), intOr(body.get("orderIndex"), 0),
                str(body.get("clientId")), keepSecret(body.get("clientSecret"), existing.get("clientSecret")),
                str(body.get("authorizeUrl")), str(body.get("tokenUrl")), str(body.get("userinfoUrl")),
                str(body.get("scopes")), str(body.get("ldapUrl")), str(body.get("ldapBaseDn")),
                str(body.get("ldapUserDnPattern")), str(body.get("ldapAttrUsername")),
                str(body.get("ldapAttrEmail")), str(body.get("samlIdpSsoUrl")),
                keepSecret(body.get("samlIdpCert"), existing.get("samlIdpCert")),
                str(body.get("samlSpEntityId")), flag(body.get("autoCreate"), true), ctx.now(), id);
        return ctx.ok(Map.of("id", id));
    }

    private Object deleteProvider(ScriptContext ctx) {
        ctx.requireAdmin();
        long id = ctx.pathId();
        providers.softDelete(ctx.now(), id);
        return ctx.ok(Map.of("deleted", 1));
    }

    /** 配置自检：按类型检查必填项是否齐（连真实 IdP 需在浏览器里点登录按钮走一遍）。 */
    private Object testProvider(ScriptContext ctx) {
        ctx.requireAdmin();
        long id = ctx.pathId();
        Map<String, Object> provider = loadEnabled(ctx, id);
        if (provider == null) {
            return ctx.error(1004, "登录方式不存在或未启用");
        }
        String type = type(provider);
        List<String> missing = new ArrayList<>();
        if ("SAML".equals(type)) {
            require(provider, "saml_idp_sso_url", "IdP SSO 地址", missing);
            require(provider, "saml_idp_cert", "IdP 证书", missing);
            require(provider, "saml_sp_entity_id", "SP EntityId", missing);
        } else if ("LDAP".equals(type)) {
            require(provider, "ldap_url", "LDAP 地址", missing);
        } else {
            require(provider, "client_id", "Client ID", missing);
            require(provider, "client_secret", "Client Secret", missing);
            require(provider, "authorize_url", "授权地址", missing);
            require(provider, "token_url", "令牌地址", missing);
            require(provider, "userinfo_url", "用户信息地址", missing);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("ok", missing.isEmpty());
        result.put("message", missing.isEmpty() ? "配置完整——到登录页点该登录方式按钮走一遍即可"
                : "缺少：" + String.join("、", missing));
        return ctx.ok(result);
    }

    // ── 内部 ─────────────────────────────────────────────────────────────

    /** 落用户 + 铸令牌 + 302 回跳前端回调页（token 或 error 放在 query）。 */
    private Object issueAndRedirect(ScriptContext ctx, long providerId, Map<String, Object> provider,
                                    String externalId, String username, String email) {
        SsoUserService.Resolved resolved = SsoUserService.resolve(ctx, providerId, externalId, username, email,
                autoCreate(provider));
        if (resolved == null) {
            return redirectError(ctx, "该账号在平台不存在，且未开启自动建号");
        }
        if (SsoUserService.totpEnabled(ctx, resolved.userId())) {
            return redirectError(ctx, "该账号已开启二步验证，请用密码登录");
        }
        String token = jwt.issue(resolved.userId(), resolved.username());
        return RawResponse.redirect(baseUrl(ctx) + "/auth/sso/callback?token="
                + URLEncoder.encode(token, StandardCharsets.UTF_8));
    }

    private String oauthAuthorizeUrl(ScriptContext ctx, long id, Map<String, Object> provider, String state) {
        OAuthPresets.Preset preset = OAuthPresets.of(type(provider));
        String authorizeUrl = first(str(provider.get("authorize_url")), preset.authorizeUrl());
        String scopes = first(str(provider.get("scopes")), preset.scopes());
        String redirectUri = baseUrl(ctx) + "/api/v1/auth/sso/" + id + "/callback";
        String separator = authorizeUrl.contains("?") ? "&" : "?";
        return authorizeUrl + separator
                + "client_id=" + enc(str(provider.get("client_id")))
                + "&redirect_uri=" + enc(redirectUri)
                + "&response_type=code"
                + "&scope=" + enc(scopes)
                + "&state=" + enc(state);
    }

    /** 回跳前端的错误页（前端读 `?error` 显示）。 */
    private RawResponse redirectError(ScriptContext ctx, String message) {
        return RawResponse.redirect(baseUrl(ctx) + "/auth/sso/callback?error=" + enc(message));
    }

    private Map<String, Object> loadEnabled(ScriptContext ctx, long id) {
        return providers.enabledById(id);
    }

    static boolean autoCreate(Map<String, Object> provider) {
        Object value = provider.get("auto_create");
        return value == null || !"0".equals(String.valueOf(value));
    }

    private Map<String, Object> tokenPayload(long userId, String username) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("accessToken", jwt.issue(userId, username));
        payload.put("tokenType", "Bearer");
        payload.put("expiresIn", jwt.getTtlSeconds());
        return payload;
    }

    /** 站点基地址（拼回调地址用）；反向代理下认 `X-Forwarded-*`。 */
    private static String baseUrl(ScriptContext ctx) {
        // S-232 P1：推导逻辑抽到 {@link Requests}（与 /system/endpoints 一处定义），这里只委托。
        return Requests.deriveBase(ctx);
    }

    private static void require(Map<String, Object> provider, String column, String label, List<String> missing) {
        Object value = provider.get(column);
        if (value == null || value.toString().isEmpty() || MASK.equals(value.toString())) {
            missing.add(label);
        }
    }

    static String type(Map<String, Object> provider) {
        Object value = provider.get("type");
        return value == null ? "" : value.toString().toUpperCase(Locale.ROOT);
    }

    static String typeOf(Object value) {
        String type = value == null ? null : value.toString().trim().toUpperCase(Locale.ROOT);
        return type != null && TYPES.contains(type) ? type : null;
    }

    static String str(Object value) {
        return value == null || value.toString().trim().isEmpty() ? null : value.toString().trim();
    }

    static Integer intOr(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        try {
            return value == null ? fallback : Integer.parseInt(value.toString().trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    static int flag(Object value, boolean fallback) {
        if (value instanceof Boolean b) {
            return b ? 1 : 0;
        }
        if (value == null) {
            return fallback ? 1 : 0;
        }
        String text = value.toString();
        if ("true".equalsIgnoreCase(text) || "1".equals(text)) {
            return 1;
        }
        if ("false".equalsIgnoreCase(text) || "0".equals(text)) {
            return 0;
        }
        return fallback ? 1 : 0;
    }

    /** 读出的密钥**掩码**（非空 → `******`）。 */
    static String maskSecret(Object value) {
        return value == null || value.toString().isEmpty() ? null : MASK;
    }

    /** 写入的密钥：原样（新建用）；`******` 视为空。 */
    static String rawSecret(Object value) {
        String text = str(value);
        return text == null || MASK.equals(text) ? null : text;
    }

    /** 写入的密钥：`******` 或空 = **保留原值**。 */
    static String keepSecret(Object value, Object existing) {
        String text = str(value);
        if (text == null || MASK.equals(text)) {
            return existing == null ? null : existing.toString();
        }
        return text;
    }

    static String first(String preferred, String fallback) {
        return preferred != null && !preferred.isEmpty() ? preferred : fallback;
    }

    static String enc(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }
}
