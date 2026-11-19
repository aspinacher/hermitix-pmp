package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.store.ProjectInsert;
import com.bb_docs.hermitix.orbit.store.ProjectMapper;
import org.apache.ibatis.session.SqlSession;

import java.util.Map;

/** 项目存取（MyBatis mapper 直连；收敛 B4d，固定 CRUD 键已删，列表动态片段留桥）。 */
public final class ProjectStore {

    private final Database database;

    public ProjectStore(Database database) {
        this.database = database;
    }

    public long countBySlug(String slug) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectMapper.class).countBySlug(slug);
        }
    }

    /** 新建；返回自增 id。 */
    public long insert(long systemId, String name, String slug, Object description,
                       String visibility, Object ownerId, String now) {
        ProjectInsert row = new ProjectInsert(systemId, name, slug, description, visibility, ownerId, now);
        try (SqlSession session = database.storeFactory().openSession(true)) {
            session.getMapper(ProjectMapper.class).insert(row);
        }
        return row.id() == null ? 0L : row.id();
    }

    public long countBySlugExcludingId(String slug, long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectMapper.class).countBySlugExcludingId(slug, id);
        }
    }

    public int update(String name, String slug, String visibility, Object description, String now, long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectMapper.class).update(name, slug, visibility, description, now, id);
        }
    }

    public int delete(String now, long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectMapper.class).delete(now, id);
        }
    }

    public Map<String, Object> bySlug(String slug) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectMapper.class).bySlug(slug);
        }
    }
}
