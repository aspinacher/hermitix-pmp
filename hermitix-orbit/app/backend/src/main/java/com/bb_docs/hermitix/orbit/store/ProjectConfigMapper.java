package com.bb_docs.hermitix.orbit.store;

import java.util.List;

import org.apache.ibatis.annotations.Param;

/** sys_project_config 映射；SQL 一律在 XML（同包 ProjectConfigMapper.xml）。 */
public interface ProjectConfigMapper {

    List<ProjectConfigEntry> all(@Param("projectId") long projectId);

    String valueByKey(@Param("projectId") long projectId, @Param("key") String key);

    int updateValue(@Param("value") String value, @Param("projectId") long projectId, @Param("key") String key);

    int insert(@Param("projectId") long projectId, @Param("key") String key, @Param("value") String value);

    int delete(@Param("projectId") long projectId, @Param("key") String key);
}
