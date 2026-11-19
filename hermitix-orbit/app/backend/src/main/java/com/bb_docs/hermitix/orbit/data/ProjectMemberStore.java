package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.store.ProjectMemberMapper;
import org.apache.ibatis.session.SqlSession;

import java.util.List;
import java.util.Map;

/** 项目成员存取（MyBatis mapper 直连；收敛 B4c，原 kernel.projectMember.* 固定键已删，rolesIn 组装留桥）。 */
public final class ProjectMemberStore {

    private final Database database;

    public ProjectMemberStore(Database database) {
        this.database = database;
    }

    public int insert(long projectId, long userId, String projectRole, String now) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectMemberMapper.class).insert(projectId, userId, projectRole, now);
        }
    }

    public List<Map<String, Object>> list(long projectId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectMemberMapper.class).list(projectId);
        }
    }

    public long count(long projectId, long userId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectMemberMapper.class).count(projectId, userId);
        }
    }

    public int updateRole(String projectRole, long projectId, long userId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectMemberMapper.class).updateRole(projectRole, projectId, userId);
        }
    }

    public int delete(long projectId, long userId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectMemberMapper.class).delete(projectId, userId);
        }
    }

    /** 用户在项目的角色；无成员行返回 null。 */
    public Map<String, Object> role(long projectId, long userId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectMemberMapper.class).role(projectId, userId);
        }
    }

    public List<Map<String, Object>> roleCounts() {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectMemberMapper.class).roleCounts();
        }
    }

    public long countByRole(String projectRole) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectMemberMapper.class).countByRole(projectRole);
        }
    }

    public int deleteByProject(long projectId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectMemberMapper.class).deleteByProject(projectId);
        }
    }
}
