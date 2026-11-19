package com.bb_docs.hermitix.orbit.store;

import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/** 登录方式配置（{@code sys_login_provider}：OAuth/LDAP/SAML）MyBatis mapper（收敛 B3a）。 */
public interface LoginProviderMapper {

    /** 登录页可用的登录方式（启用且未删，排序）。 */
    List<Map<String, Object>> enabled();

    /** 管理端全量（含密钥字段，前端脱敏由路由层做）。 */
    List<Map<String, Object>> all();

    long insert(LoginProviderInsert row);

    /** id + client_secret/saml_idp_cert（更新时保留原密钥用）。 */
    Map<String, Object> secretsById(@Param("id") long id);

    int update(@Param("type") String type, @Param("name") String name, @Param("enabled") int enabled,
               @Param("orderIndex") int orderIndex, @Param("clientId") String clientId,
               @Param("clientSecret") String clientSecret, @Param("authorizeUrl") String authorizeUrl,
               @Param("tokenUrl") String tokenUrl, @Param("userinfoUrl") String userinfoUrl,
               @Param("scopes") String scopes, @Param("ldapUrl") String ldapUrl,
               @Param("ldapBaseDn") String ldapBaseDn, @Param("ldapUserDnPattern") String ldapUserDnPattern,
               @Param("ldapAttrUsername") String ldapAttrUsername, @Param("ldapAttrEmail") String ldapAttrEmail,
               @Param("samlIdpSsoUrl") String samlIdpSsoUrl, @Param("samlIdpCert") String samlIdpCert,
               @Param("samlSpEntityId") String samlSpEntityId, @Param("autoCreate") int autoCreate,
               @Param("now") String now, @Param("id") long id);

    int softDelete(@Param("now") String now, @Param("id") long id);

    /** 全列（授权跳转前按 id 取完整配置）。 */
    Map<String, Object> enabledById(@Param("id") long id);
}
