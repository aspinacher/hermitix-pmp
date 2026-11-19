package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.store.LoginProviderInsert;
import com.bb_docs.hermitix.orbit.store.LoginProviderMapper;
import org.apache.ibatis.session.SqlSession;

import java.util.List;
import java.util.Map;

/** 登录方式配置存取（MyBatis mapper 直连；收敛 B3a，原 kernel.loginProvider.* 键已删）。 */
public final class LoginProviderStore {

    private final Database database;

    public LoginProviderStore(Database database) {
        this.database = database;
    }

    public List<Map<String, Object>> enabled() {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(LoginProviderMapper.class).enabled();
        }
    }

    public List<Map<String, Object>> all() {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(LoginProviderMapper.class).all();
        }
    }

    /** 新建；返回自增 id。 */
    public long insert(LoginProviderInsert row) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            session.getMapper(LoginProviderMapper.class).insert(row);
        }
        return row.id() == null ? 0L : row.id();
    }

    public Map<String, Object> secretsById(long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(LoginProviderMapper.class).secretsById(id);
        }
    }

    public int update(String type, String name, int enabled, int orderIndex, String clientId,
                      String clientSecret, String authorizeUrl, String tokenUrl, String userinfoUrl,
                      String scopes, String ldapUrl, String ldapBaseDn, String ldapUserDnPattern,
                      String ldapAttrUsername, String ldapAttrEmail, String samlIdpSsoUrl,
                      String samlIdpCert, String samlSpEntityId, int autoCreate, String now, long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(LoginProviderMapper.class)
                    .update(type, name, enabled, orderIndex, clientId, clientSecret, authorizeUrl, tokenUrl,
                            userinfoUrl, scopes, ldapUrl, ldapBaseDn, ldapUserDnPattern, ldapAttrUsername,
                            ldapAttrEmail, samlIdpSsoUrl, samlIdpCert, samlSpEntityId, autoCreate, now, id);
        }
    }

    public int softDelete(String now, long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(LoginProviderMapper.class).softDelete(now, id);
        }
    }

    public Map<String, Object> enabledById(long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(LoginProviderMapper.class).enabledById(id);
        }
    }
}
