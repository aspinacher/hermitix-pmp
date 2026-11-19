package com.bb_docs.hermitix.orbit.store;

import org.apache.ibatis.annotations.Param;

import java.util.Map;

/** 登录失败锁定计数（{@code sys_login_attempt}，一用户名一行）MyBatis mapper（收敛 B2）。 */
public interface LoginAttemptMapper {

    /** 锁定到点；无行或未锁为 null（列类型 datetime，值可能是 LocalDateTime——交由 Timestamps.canonical 归一）。 */
    Map<String, Object> lockedUntil(@Param("username") String username);

    /** 当前连续失败次数；无行为 null。 */
    Map<String, Object> failCount(@Param("username") String username);

    /** 无行时插入；username 为主键，无需回填。 */
    int insert(@Param("username") String username, @Param("failCount") int failCount,
               @Param("lockedUntil") String lockedUntil, @Param("now") String now);

    int update(@Param("failCount") int failCount, @Param("lockedUntil") String lockedUntil,
               @Param("now") String now, @Param("username") String username);

    int clear(@Param("username") String username);
}
