package com.bb_docs.hermitix.orbit.store;

import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/** 通知偏好（{@code me_message_pref}：用户 × 类别）MyBatis mapper（收敛 B2b）。 */
public interface MessagePreferenceMapper {

    /** 本人的偏好覆盖行（键与原 catalog 一致：category/inapp/email）。 */
    List<Map<String, Object>> byUser(@Param("userId") long userId);

    int deleteByUser(@Param("userId") long userId);

    int insert(@Param("userId") long userId, @Param("category") String category,
               @Param("inapp") int inapp, @Param("email") int email);
}
