package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.store.UserInsert;
import com.bb_docs.hermitix.orbit.store.UserMapper;
import org.apache.ibatis.session.SqlSession;

import java.util.List;
import java.util.Map;

/** 用户域存取（MyBatis mapper 直连；收敛 B4a，原 kernel.user.* 大部分键已删，动态拼接的 options/where 留桥）。 */
public final class UserStore {

    private final Database database;

    public UserStore(Database database) {
        this.database = database;
    }

    public Map<String, Object> byUsername(String username) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(UserMapper.class).byUsername(username);
        }
    }

    public long count() {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(UserMapper.class).count();
        }
    }

    public Map<String, Object> idByUsername(String username) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(UserMapper.class).idByUsername(username);
        }
    }

    public Map<String, Object> idById(long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(UserMapper.class).idById(id);
        }
    }

    public Map<String, Object> byId(long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(UserMapper.class).byId(id);
        }
    }

    public Map<String, Object> idByEmail(String email) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(UserMapper.class).idByEmail(email);
        }
    }

    public Map<String, Object> usernameEnabledById(long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(UserMapper.class).usernameEnabledById(id);
        }
    }

    public long countById(long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(UserMapper.class).countById(id);
        }
    }

    public List<String> usernames() {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(UserMapper.class).usernames();
        }
    }

    public List<String> roles(long userId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(UserMapper.class).roles(userId);
        }
    }

    public int updatePassword(String password, long tokenEpoch, String now, long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(UserMapper.class).updatePassword(password, tokenEpoch, now, id);
        }
    }

    public int updateProfile(String nickname, String email, String phone, String department,
                             String avatar, String now, long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(UserMapper.class)
                    .updateProfile(nickname, email, phone, department, avatar, now, id);
        }
    }

    /**
     * 注册：用户与「首用户 ADMIN 角色」在**一个事务**内写入（要么都成，要么都不成）。
     *
     * @param firstRole 首用户要授予的角色码；传入 null 表示非首用户（不写角色）
     * @return 新用户 id
     */
    public long register(String username, String password, String nickname, String email,
                         String now, String firstRole) {
        try (SqlSession session = database.storeFactory().openSession(false)) {
            UserMapper mapper = session.getMapper(UserMapper.class);
            var row = new UserInsert(username, password, nickname, email, now);
            mapper.insert(row);
            long id = row.id() == null ? 0L : row.id();
            if (id == 0) {
                // MySQL 自增 id：driver 回填；H2 走 useGeneratedKeys 同样回填（store 层统一口径）
                Map<String, Object> fallback = mapper.idByUsername(username);
                id = fallback == null ? 0L : ((Number) fallback.get("id")).longValue();
            }
            if (firstRole != null) {
                mapper.insertRole(id, firstRole);
            }
            session.commit();
            return id;
        } catch (RuntimeException ex) {
            throw ex;
        }
    }
}
