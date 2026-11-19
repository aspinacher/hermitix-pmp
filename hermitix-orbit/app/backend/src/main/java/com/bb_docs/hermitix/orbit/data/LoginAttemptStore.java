package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.store.LoginAttemptMapper;
import org.apache.ibatis.session.SqlSession;

import java.util.Map;

/** 登录失败锁定存取（MyBatis mapper 直连；收敛 B2，原 kernel.login.* 键已删，clear 为物理删除同原语义）。 */
public final class LoginAttemptStore {

    private final Database database;

    public LoginAttemptStore(Database database) {
        this.database = database;
    }

    public Map<String, Object> lockedUntil(String username) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(LoginAttemptMapper.class).lockedUntil(username);
        }
    }

    public Map<String, Object> failCount(String username) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(LoginAttemptMapper.class).failCount(username);
        }
    }

    public int insert(String username, int failCount, String lockedUntil, String now) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(LoginAttemptMapper.class).insert(username, failCount, lockedUntil, now);
        }
    }

    public int update(int failCount, String lockedUntil, String now, String username) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(LoginAttemptMapper.class).update(failCount, lockedUntil, now, username);
        }
    }

    public int clear(String username) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(LoginAttemptMapper.class).clear(username);
        }
    }
}
