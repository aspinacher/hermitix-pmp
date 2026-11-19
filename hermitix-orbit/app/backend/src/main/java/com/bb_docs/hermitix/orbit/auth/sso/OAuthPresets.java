package com.bb_docs.hermitix.orbit.auth.sso;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * OAuth2/OIDC 的**预设**：按登录方式 `type` 给出默认的 authorize/token/userinfo 地址、默认 scope，
 * 以及**用户信息字段映射**（不同 IdP 返回的 JSON 字段名不一样，登录要用哪个当用户名 / 邮箱 / 外部 id）。
 *
 * <p>预设只是**预填**——配置页里每个字段都可改，所以接自建 / 定制 IdP 也没问题（选「通用 OAuth2/OIDC」自己填）。</p>
 */
final class OAuthPresets {

    private OAuthPresets() {
    }

    /**
     * @param authorizeUrl 授权端点（浏览器跳过去）
     * @param tokenUrl     令牌端点（用 code 换 access_token）
     * @param userinfoUrl  用户信息端点（用 access_token 取用户）
     * @param scopes       默认 scope（空格分隔）
     * @param idField      userinfo 里「外部唯一 id」的字段名
     * @param usernameField userinfo 里「用户名」的字段名
     * @param emailField   userinfo 里「邮箱」的字段名
     */
    record Preset(String authorizeUrl, String tokenUrl, String userinfoUrl, String scopes,
                  String idField, String usernameField, String emailField) {
    }

    private static final Preset GENERIC = new Preset("", "", "", "openid profile email", "sub", "preferred_username", "email");

    private static final Map<String, Preset> PRESETS = new LinkedHashMap<>();

    static {
        PRESETS.put("OIDC", GENERIC);
        PRESETS.put("OAUTH2", new Preset("", "", "", "read", "id", "username", "email"));
        // S-130：厂商专属预设（GitHub / GitLab / Google / 企微 / 钉钉 / 飞书）**已移除**——
        // 登录方式只保留通用协议；接这些 IdP 时用「通用 OAuth2 / OIDC」自行填端点与字段映射。
    }

    /** 取预设（未知 type 回落到通用 OIDC）。 */
    static Preset of(String type) {
        Preset preset = PRESETS.get(type == null ? "" : type.toUpperCase(java.util.Locale.ROOT));
        return preset == null ? GENERIC : preset;
    }

    /** 该 type 是否走浏览器**重定向**流（OAuth/SAML）；否则是**凭据**流（LDAP）。 */
    static boolean isRedirectType(String type) {
        String t = type == null ? "" : type.toUpperCase(java.util.Locale.ROOT);
        return !"LDAP".equals(t);
    }
}
