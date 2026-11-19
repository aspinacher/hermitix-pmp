package com.bb_docs.hermitix.orbit.store;

/** {@code sys_login_provider} 的 insert 参数载体（可变）：自增 id 经 XML keyProperty 回填。 */
public final class LoginProviderInsert {

    private Long id;
    private String type;
    private String name;
    private Integer enabled;
    private Integer orderIndex;
    private String clientId;
    private String clientSecret;
    private String authorizeUrl;
    private String tokenUrl;
    private String userinfoUrl;
    private String scopes;
    private String ldapUrl;
    private String ldapBaseDn;
    private String ldapUserDnPattern;
    private String ldapAttrUsername;
    private String ldapAttrEmail;
    private String samlIdpSsoUrl;
    private String samlIdpCert;
    private String samlSpEntityId;
    private Integer autoCreate;
    private String createTime;
    private String updateTime;

    public Long id() { return id; }
    public void setId(Long id) { this.id = id; }
    public String type() { return type; }
    public void setType(String type) { this.type = type; }
    public String name() { return name; }
    public void setName(String name) { this.name = name; }
    public Integer enabled() { return enabled; }
    public void setEnabled(Integer enabled) { this.enabled = enabled; }
    public Integer orderIndex() { return orderIndex; }
    public void setOrderIndex(Integer orderIndex) { this.orderIndex = orderIndex; }
    public String clientId() { return clientId; }
    public void setClientId(String clientId) { this.clientId = clientId; }
    public String clientSecret() { return clientSecret; }
    public void setClientSecret(String clientSecret) { this.clientSecret = clientSecret; }
    public String authorizeUrl() { return authorizeUrl; }
    public void setAuthorizeUrl(String authorizeUrl) { this.authorizeUrl = authorizeUrl; }
    public String tokenUrl() { return tokenUrl; }
    public void setTokenUrl(String tokenUrl) { this.tokenUrl = tokenUrl; }
    public String userinfoUrl() { return userinfoUrl; }
    public void setUserinfoUrl(String userinfoUrl) { this.userinfoUrl = userinfoUrl; }
    public String scopes() { return scopes; }
    public void setScopes(String scopes) { this.scopes = scopes; }
    public String ldapUrl() { return ldapUrl; }
    public void setLdapUrl(String ldapUrl) { this.ldapUrl = ldapUrl; }
    public String ldapBaseDn() { return ldapBaseDn; }
    public void setLdapBaseDn(String ldapBaseDn) { this.ldapBaseDn = ldapBaseDn; }
    public String ldapUserDnPattern() { return ldapUserDnPattern; }
    public void setLdapUserDnPattern(String ldapUserDnPattern) { this.ldapUserDnPattern = ldapUserDnPattern; }
    public String ldapAttrUsername() { return ldapAttrUsername; }
    public void setLdapAttrUsername(String ldapAttrUsername) { this.ldapAttrUsername = ldapAttrUsername; }
    public String ldapAttrEmail() { return ldapAttrEmail; }
    public void setLdapAttrEmail(String ldapAttrEmail) { this.ldapAttrEmail = ldapAttrEmail; }
    public String samlIdpSsoUrl() { return samlIdpSsoUrl; }
    public void setSamlIdpSsoUrl(String samlIdpSsoUrl) { this.samlIdpSsoUrl = samlIdpSsoUrl; }
    public String samlIdpCert() { return samlIdpCert; }
    public void setSamlIdpCert(String samlIdpCert) { this.samlIdpCert = samlIdpCert; }
    public String samlSpEntityId() { return samlSpEntityId; }
    public void setSamlSpEntityId(String samlSpEntityId) { this.samlSpEntityId = samlSpEntityId; }
    public Integer autoCreate() { return autoCreate; }
    public void setAutoCreate(Integer autoCreate) { this.autoCreate = autoCreate; }
    public String createTime() { return createTime; }
    public void setCreateTime(String createTime) { this.createTime = createTime; }
    public String updateTime() { return updateTime; }
    public void setUpdateTime(String updateTime) { this.updateTime = updateTime; }
}
