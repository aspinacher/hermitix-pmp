package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.store.SsoIdentityMapper;
import org.apache.ibatis.session.SqlSession;

import java.util.Map;

/** SSO 身份绑定存取（MyBatis mapper 直连；收敛 B3a，原 kernel.sso.identity.* 键已删）。 */
public final class SsoIdentityStore {

    private final Database database;

    public SsoIdentityStore(Database database) {
        this.database = database;
    }

    public Map<String, Object> userId(long providerId, String externalId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(SsoIdentityMapper.class).userId(providerId, externalId);
        }
    }

    public Map<String, Object> userIdRaw(long providerId, String externalId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(SsoIdentityMapper.class).userIdRaw(providerId, externalId);
        }
    }

    public int insert(long providerId, String externalId, long userId, String now) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(SsoIdentityMapper.class).insert(providerId, externalId, userId, now);
        }
    }
}
