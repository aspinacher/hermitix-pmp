package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.store.SystemInsert;
import com.bb_docs.hermitix.orbit.store.SystemMapper;
import org.apache.ibatis.session.SqlSession;

import java.util.Map;

/** 被测系统存取（MyBatis mapper 直连；收敛 B4d，固定 CRUD 键已删，列表动态片段留桥）。 */
public final class SystemStore {

    private final Database database;

    public SystemStore(Database database) {
        this.database = database;
    }

    public long countByCode(String code) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(SystemMapper.class).countByCode(code);
        }
    }

    /** 新建；返回自增 id。 */
    public long insert(String name, String code, Object description, Object ownerId, String now) {
        SystemInsert row = new SystemInsert(name, code, description, ownerId, now);
        try (SqlSession session = database.storeFactory().openSession(true)) {
            session.getMapper(SystemMapper.class).insert(row);
        }
        return row.id() == null ? 0L : row.id();
    }

    public long countByCodeExcludingId(String code, long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(SystemMapper.class).countByCodeExcludingId(code, id);
        }
    }

    public int update(String name, String code, Object description, String now, long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(SystemMapper.class).update(name, code, description, now, id);
        }
    }

    public long countProjects(long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(SystemMapper.class).countProjects(id);
        }
    }

    public int delete(String now, long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(SystemMapper.class).delete(now, id);
        }
    }

    public Map<String, Object> byCode(String code) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(SystemMapper.class).byCode(code);
        }
    }

    public long countById(long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(SystemMapper.class).countById(id);
        }
    }

    /** 连通性探针（dbcheck）。 */
    public long ping() {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(SystemMapper.class).ping();
        }
    }

    /** /system/ping 端点形状：返回 {one: 1} 行（与原 catalog 一致）。 */
    public Map<String, Object> pingRow() {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(SystemMapper.class).pingRow();
        }
    }
}
