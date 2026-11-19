package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.store.MessageMapper;
import org.apache.ibatis.session.SqlSession;

/** 站内消息存取（MyBatis mapper 直连；收敛 B2b 先收未读数，列表/已读态下一批随 me_message 收编）。 */
public final class MessageStore {

    private final Database database;

    public MessageStore(Database database) {
        this.database = database;
    }

    public long unreadCount(long recipientId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(MessageMapper.class).unreadCount(recipientId);
        }
    }

    /** 写入一条站内消息（唯一写入方 = NotifyKit）。 */
    public int insert(long recipientId, String category, String title, String body,
                      String targetType, String targetId, Object projectId, String workType, String now) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(MessageMapper.class)
                    .insert(recipientId, category, title, body, targetType, targetId, projectId, workType, now);
        }
    }

    public int markRead(String now, long id, long recipientId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(MessageMapper.class).markRead(now, id, recipientId);
        }
    }

    public int markAllRead(String now, long recipientId) {
        try (SqlSession session = database.storeFactory().openSession(true)) {
            return session.getMapper(MessageMapper.class).markAllRead(now, recipientId);
        }
    }
}
