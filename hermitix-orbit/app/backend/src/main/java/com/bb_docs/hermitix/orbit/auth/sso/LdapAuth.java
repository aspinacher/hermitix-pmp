package com.bb_docs.hermitix.orbit.auth.sso;

import java.util.Hashtable;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.naming.Context;
import javax.naming.NamingEnumeration;
import javax.naming.directory.Attributes;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;
import javax.naming.directory.SearchControls;
import javax.naming.directory.SearchResult;

/**
 * LDAP / AD 登录：用 **JNDI 直接 bind** 校验账号密码（不引目录库）。
 *
 * <p>用户 DN 由 `ldap_user_dn_pattern`（含 `{0}` 占位符，替换成用户名）拼出；没配则回落 `uid=用户名,baseDn`。
 * bind 成功后（可选）在 `baseDn` 下按用户名搜一次，读出邮箱等属性。</p>
 */
final class LdapAuth {

    private LdapAuth() {
    }

    /** bind 校验；成功返回 `{username, email}`（email 可能为 null），失败 / 密码为空返回 null。 */
    static Map<String, Object> authenticate(String ldapUrl, String userDnPattern, String baseDn,
                                            String attrUsername, String attrEmail,
                                            String username, String password) {
        if (ldapUrl == null || ldapUrl.isEmpty() || username == null || username.isEmpty()
                || password == null || password.isEmpty()) {
            return null;
        }
        String userAttr = attrUsername == null || attrUsername.isEmpty() ? "uid" : attrUsername;
        String dn = userDnPattern != null && userDnPattern.contains("{0}")
                ? userDnPattern.replace("{0}", username)
                : userAttr + "=" + username + (baseDn != null && !baseDn.isEmpty() ? "," + baseDn : "");

        Hashtable<String, String> env = new Hashtable<>();
        env.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.ldap.LdapCtxFactory");
        env.put(Context.PROVIDER_URL, ldapUrl);
        env.put(Context.SECURITY_AUTHENTICATION, "simple");
        env.put(Context.SECURITY_PRINCIPAL, dn);
        env.put(Context.SECURITY_CREDENTIALS, password);
        env.put("com.sun.jndi.ldap.connect.timeout", "4000");
        env.put("com.sun.jndi.ldap.read.timeout", "6000");

        DirContext context = null;
        try {
            context = new InitialDirContext(env);   // bind 失败会抛 NamingException
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("username", username);
            result.put("email", lookupEmail(context, baseDn, userAttr, attrEmail, username));
            return result;
        } catch (Exception ignored) {
            return null;
        } finally {
            if (context != null) {
                try {
                    context.close();
                } catch (Exception ignored) {
                    // 关连接失败无所谓
                }
            }
        }
    }

    /** 在 baseDn 下按 `用户名属性=username` 搜一次，读邮箱属性（读不到返回 null）。 */
    private static String lookupEmail(DirContext context, String baseDn, String userAttr,
                                      String attrEmail, String username) {
        if (baseDn == null || baseDn.isEmpty() || attrEmail == null || attrEmail.isEmpty()) {
            return null;
        }
        try {
            SearchControls controls = new SearchControls();
            controls.setSearchScope(SearchControls.SUBTREE_SCOPE);
            controls.setReturningAttributes(new String[]{attrEmail});
            NamingEnumeration<SearchResult> found = context.search(baseDn, "(" + userAttr + "=" + username + ")", controls);
            if (found.hasMore()) {
                Attributes attributes = found.next().getAttributes();
                if (attributes.get(attrEmail) != null) {
                    return String.valueOf(attributes.get(attrEmail).get());
                }
            }
        } catch (Exception ignored) {
            // 属性读取失败不影响登录
        }
        return null;
    }
}
