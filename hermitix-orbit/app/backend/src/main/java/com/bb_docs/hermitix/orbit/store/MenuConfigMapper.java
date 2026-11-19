package com.bb_docs.hermitix.orbit.store;

import java.util.List;

import org.apache.ibatis.annotations.Param;

/** sys_menu_config 映射；SQL 一律在 XML（同包 MenuConfigMapper.xml）。 */
public interface MenuConfigMapper {

    List<MenuOverride> all();

    int clear();

    int insert(@Param("menuKey") String menuKey, @Param("title") String title, @Param("icon") String icon,
               @Param("orderIndex") Integer orderIndex, @Param("visible") Integer visible);
}
