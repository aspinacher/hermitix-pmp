package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.store.ProjectRoleMapper;
import org.apache.ibatis.session.SqlSession;

import java.util.List;
import java.util.Map;

/** 项目角色管理端存取（MyBatis mapper 直连；收敛 B4c，原 kernel.projectRole(.Permission).* 管理键已删）。 */
public final class ProjectRoleAdminStore {

    private final Database database;

    public ProjectRoleAdminStore(Database database) {
        this.database = database;
    }

    public List<Map<String, Object>> all() {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectRoleMapper.class).all();
        }
    }

    public Map<String, Object> idByCode(String code) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectRoleMapper.class).idByCode(code);
        }
    }

    /** 新建；code 唯一，插后按 code 回查 id。 */
    public long insert(String code, String name, String description) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            session.getMapper(ProjectRoleMapper.class).insert(code, name, description);
        }
        Map<String, Object> row = idByCode(code);
        return row == null ? 0L : ((Number) row.get("id")).longValue();
    }

    public int update(String name, String description, long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectRoleMapper.class).update(name, description, id);
        }
    }

    public Map<String, Object> codeBuiltinById(long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectRoleMapper.class).codeBuiltinById(id);
        }
    }

    public int delete(long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectRoleMapper.class).delete(id);
        }
    }

    public Map<String, Object> codeById(long id) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectRoleMapper.class).codeById(id);
        }
    }

    public List<Map<String, Object>> permissionsAll() {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectRoleMapper.class).permissionsAll();
        }
    }

    public int deletePermissionsByRole(String roleCode) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectRoleMapper.class).deletePermissionsByRole(roleCode);
        }
    }

    public int insertPermission(String roleCode, String permissionCode) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(ProjectRoleMapper.class).insertPermission(roleCode, permissionCode);
        }
    }
}
