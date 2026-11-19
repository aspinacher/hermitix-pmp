package com.bb_docs.hermitix.orbit.store;

import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/** 项目成员（{@code sys_project_member}）MyBatis mapper（收敛 B4c；rolesIn 的 IN 组装留桥）。 */
public interface ProjectMemberMapper {

    int insert(@Param("projectId") long projectId, @Param("userId") long userId,
               @Param("projectRole") String projectRole, @Param("now") String now);

    List<Map<String, Object>> list(@Param("projectId") long projectId);

    long count(@Param("projectId") long projectId, @Param("userId") long userId);

    int updateRole(@Param("projectRole") String projectRole, @Param("projectId") long projectId,
                   @Param("userId") long userId);

    int delete(@Param("projectId") long projectId, @Param("userId") long userId);

    Map<String, Object> role(@Param("projectId") long projectId, @Param("userId") long userId);

    List<Map<String, Object>> roleCounts();

    long countByRole(@Param("projectRole") String projectRole);

    int deleteByProject(@Param("projectId") long projectId);

}
