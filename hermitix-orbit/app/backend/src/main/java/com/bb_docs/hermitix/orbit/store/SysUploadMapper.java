package com.bb_docs.hermitix.orbit.store;

import org.apache.ibatis.annotations.Param;

import java.util.Map;

/**
 * 编辑器上传记录（{@code sys_upload}：token → 存储键）的 MyBatis mapper（P2 数据层迁移，
 * 41 册 §3.2-3 事务桥收敛第一批）。
 */
public interface SysUploadMapper {

    /** 记一行上传记录；token 为主键（调用方生成的长随机串）。 */
    int insert(SysUploadInsert row);

    /** 按 token 取一行（匿名下载用）；列别名与迁移前 catalog 一致（storedKey/contentType）。 */
    Map<String, Object> byToken(@Param("token") String token);
}
