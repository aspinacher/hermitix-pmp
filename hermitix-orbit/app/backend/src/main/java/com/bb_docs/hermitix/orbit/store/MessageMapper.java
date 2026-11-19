package com.bb_docs.hermitix.orbit.store;

import org.apache.ibatis.annotations.Param;

/** 站内消息（{@code me_message}，收件侧只读与已读态）MyBatis mapper（收敛 B2b：先收未读数，列表/已读下一批）。 */
public interface MessageMapper {

    /** 未读消息数（页头角标）。 */
    long unreadCount(@Param("recipientId") long recipientId);

    /** 写入一条站内消息（read_at 恒为 NULL——新消息必未读，与原 catalog 逐字对齐）。 */
    int insert(@Param("recipientId") long recipientId, @Param("category") String category,
               @Param("title") String title, @Param("body") String body,
               @Param("targetType") String targetType, @Param("targetId") String targetId,
               @Param("projectId") Object projectId, @Param("workType") String workType,
               @Param("now") String now);

    /** 单条已读（幂等）：只认「本人的」消息。 */
    int markRead(@Param("now") String now, @Param("id") long id, @Param("recipientId") long recipientId);

    /** 全部已读：本人所有未读置为已读。 */
    int markAllRead(@Param("now") String now, @Param("recipientId") long recipientId);
}
