package com.bb_docs.hermitix.orbit.store;

import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/**
 * 项目角色（{@code sys_project_role}/{@code sys_project_role_permission}）MyBatis mapper
 * （收敛 B4c：管理端 CRUD + 授权保存；授权**读**路径 security/ProjectRoleStore 留桥——
 * 带 S-54 表空回落与容错语义，非单表 CRUD）。
 */
public interface ProjectRoleMapper {

    List<Map<String, Object>> all();

    Map<String, Object> idByCode(@Param("code") String code);

    long insert(@Param("code") String code, @Param("name") String name, @Param("description") String description);

    int update(@Param("name") String name, @Param("description") String description, @Param("id") long id);

    Map<String, Object> codeBuiltinById(@Param("id") long id);

    int delete(@Param("id") long id);

    Map<String, Object> codeById(@Param("id") long id);

    List<Map<String, Object>> permissionsAll();

    int deletePermissionsByRole(@Param("roleCode") String roleCode);

    int insertPermission(@Param("roleCode") String roleCode, @Param("permissionCode") String permissionCode);
}
