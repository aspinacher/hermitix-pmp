package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.store.ProjectIterationInsert;
import com.bb_docs.hermitix.orbit.store.ProjectIterationMapper;
import org.apache.ibatis.session.SqlSession;

import java.util.List;
import java.util.Map;

/** 项目迭代存取（MyBatis mapper 直连；41 册 §3.2-3 收敛 B2，原 kernel.iteration.* 键已删）。 */
public final class ProjectIterationStore {

    private final Database database;

    public ProjectIterationStore(Database database) {
        this.database = database;
    }

    public List<Map<String, Object>> listByProject(long projectId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectIterationMapper.class).listByProject(projectId);
        }
    }

    /** 新建；返回自增 id。 */
    public long insert(long projectId, String name, String code, String goal,
                       String startDate, String endDate, String status, String now) {
        ProjectIterationInsert row = new ProjectIterationInsert(projectId, name, code, goal,
                startDate, endDate, status, now, now);
        try (SqlSession session = database.storeFactory().openSession(true)) {
            session.getMapper(ProjectIterationMapper.class).insert(row);
        }
        return row.id() == null ? 0L : row.id();
    }

    public Map<String, Object> idStatus(long id, long projectId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectIterationMapper.class).idStatus(id, projectId);
        }
    }

    public int update(long id, String name, String code, String goal, String startDate,
                      String endDate, String status, String now) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectIterationMapper.class)
                    .update(id, name, code, goal, startDate, endDate, status, now);
        }
    }

    public int softDelete(long id, long projectId, String now) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectIterationMapper.class).softDelete(id, projectId, now);
        }
    }
}
