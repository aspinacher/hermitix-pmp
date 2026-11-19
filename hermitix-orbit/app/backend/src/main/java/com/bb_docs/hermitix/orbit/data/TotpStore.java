package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.store.TotpMapper;
import org.apache.ibatis.session.SqlSession;

import java.util.Map;

/** 二步验证存取（MyBatis mapper 直连；收敛 B4b，原 kernel.totp.* 键已删，enable 修正为真 update）。 */
public final class TotpStore {

    private final Database database;

    public TotpStore(Database database) {
        this.database = database;
    }

    public Map<String, Object> byUser(long userId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(TotpMapper.class).byUser(userId);
        }
    }

    public Map<String, Object> enabled(long userId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(TotpMapper.class).enabled(userId);
        }
    }

    public Map<String, Object> secret(long userId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(TotpMapper.class).secret(userId);
        }
    }

    public int reset(String secret, String now, long userId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(TotpMapper.class).reset(secret, now, userId);
        }
    }

    public int insertDisabled(long userId, String secret, String now) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(TotpMapper.class).insertDisabled(userId, secret, now);
        }
    }

    public int enable(String now, long userId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(TotpMapper.class).enable(now, userId);
        }
    }

    public int disable(String now, long userId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(TotpMapper.class).disable(now, userId);
        }
    }
}
