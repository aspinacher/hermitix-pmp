package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.store.MessagePreferenceMapper;
import org.apache.ibatis.session.SqlSession;

import java.util.List;
import java.util.Map;

/**
 * 通知偏好存取（MyBatis mapper 直连；收敛 B2b）。replaceAll 仍保持「先删后插、各自自动提交」的
 * 原语义（整表替换，避免逐条 upsert 的方言差异）——调用方在同一 store 方法内顺序执行。
 */
public final class MessagePreferenceStore {

    private final Database database;

    public MessagePreferenceStore(Database database) {
        this.database = database;
    }

    public List<Map<String, Object>> byUser(long userId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(MessagePreferenceMapper.class).byUser(userId);
        }
    }

    public int deleteByUser(long userId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(MessagePreferenceMapper.class).deleteByUser(userId);
        }
    }

    public int insert(long userId, String category, int inapp, int email) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(MessagePreferenceMapper.class).insert(userId, category, inapp, email);
        }
    }
}
