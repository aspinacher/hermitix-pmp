package com.bb_docs.hermitix.orbit.store;

import java.util.List;

import org.apache.ibatis.annotations.Param;

/** sys_config 映射；SQL 一律在 XML（同包 SystemConfigMapper.xml，规范 §5）。 */
public interface SystemConfigMapper {

    List<SystemConfigEntry> all();

    String valueByKey(@Param("key") String key);

    int updateValue(@Param("value") String value, @Param("key") String key);

    int insert(@Param("key") String key, @Param("value") String value);
}
