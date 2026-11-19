package com.bb_docs.hermitix.orbit.store;

import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/** 项目迭代（{@code sys_project_iteration}）MyBatis mapper（41 册 §3.2-3 事务桥收敛 B2）。 */
public interface ProjectIterationMapper {

    List<Map<String, Object>> listByProject(@Param("projectId") long projectId);

    long insert(ProjectIterationInsert row);

    Map<String, Object> idStatus(@Param("id") long id, @Param("projectId") long projectId);

    int update(@Param("id") long id, @Param("name") String name, @Param("code") String code,
               @Param("goal") String goal, @Param("startDate") String startDate,
               @Param("endDate") String endDate, @Param("status") String status, @Param("now") String now);

    int softDelete(@Param("id") long id, @Param("projectId") long projectId, @Param("now") String now);
}
