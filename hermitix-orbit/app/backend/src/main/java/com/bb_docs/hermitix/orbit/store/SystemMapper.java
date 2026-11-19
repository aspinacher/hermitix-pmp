package com.bb_docs.hermitix.orbit.store;

import org.apache.ibatis.annotations.Param;

import java.util.Map;

/** 被测系统（{@code sys_system}）MyBatis mapper（收敛 B4d；where/list 动态片段留桥）。 */
public interface SystemMapper {

    long countByCode(@Param("code") String code);

    long insert(SystemInsert row);

    long countByCodeExcludingId(@Param("code") String code, @Param("id") long id);

    int update(@Param("name") String name, @Param("code") String code,
               @Param("description") Object description, @Param("now") String now, @Param("id") long id);

    long countProjects(@Param("id") long id);

    /** 软删并给 code 追加 #deleted-<id> 后缀，释放唯一键 uk_sys_system_code。 */
    int delete(@Param("now") String now, @Param("id") long id);

    Map<String, Object> byCode(@Param("code") String code);

    long countById(@Param("id") long id);

    /** 连通性探针。 */
    long ping();

    /** /system/ping 端点形状：返回 {one: 1} 行。 */
    Map<String, Object> pingRow();
}
