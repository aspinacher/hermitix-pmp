package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.store.SysUploadInsert;
import com.bb_docs.hermitix.orbit.store.SysUploadMapper;
import org.apache.ibatis.session.SqlSession;

import java.util.Map;

/**
 * 编辑器上传记录存取（{@code sys_upload}：token → 存储键）——MyBatis mapper 直连
 * （41 册 §3.2-3 事务桥收敛第一批：原 {@code kernel.upload.insert}/{@code kernel.upload.byToken}
 * 两个 SQL 目录键收编入本 store，kernel.sql 中相应键已删）。
 */
public final class SysUploadStore {

    private final Database database;

    public SysUploadStore(Database database) {
        this.database = database;
    }

    /** 记一行上传记录。 */
    public void insert(String token, String storedKey, String filename, String contentType,
                       long size, String creator, String now) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            session.getMapper(SysUploadMapper.class).insert(
                    new SysUploadInsert(token, storedKey, filename, contentType, size, creator, now));
        }
    }

    /** 按 token 取一行；不存在返回 null。 */
    public Map<String, Object> byToken(String token) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(SysUploadMapper.class).byToken(token);
        }
    }
}
