package com.bb_docs.hermitix.orbit.store;

import org.apache.ibatis.annotations.Param;

import java.util.Map;

/** 项目（{@code sys_project}）MyBatis mapper（收敛 B4d；where/list/mine/sort 动态片段留桥）。 */
public interface ProjectMapper {

    long countBySlug(@Param("slug") String slug);

    long insert(ProjectInsert row);

    long countBySlugExcludingId(@Param("slug") String slug, @Param("id") long id);

    int update(@Param("name") String name, @Param("slug") String slug, @Param("visibility") String visibility,
               @Param("description") Object description, @Param("now") String now, @Param("id") long id);

    /** 软删并给 slug 追加 #deleted-<id> 后缀，释放唯一键 uk_sys_project_slug。 */
    int delete(@Param("now") String now, @Param("id") long id);

    Map<String, Object> bySlug(@Param("slug") String slug);
}
