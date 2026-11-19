package com.bb_docs.hermitix.orbit.store;

import org.apache.ibatis.annotations.Param;

import java.util.Map;

/**
 * 二步验证（{@code sys_user_totp}：一用户一行）MyBatis mapper（收敛 B4b，原 kernel.totp.* 8 键逐句对照收编）。
 */
public interface TotpMapper {

    Map<String, Object> byUser(@Param("userId") long userId);

    Map<String, Object> enabled(@Param("userId") long userId);

    Map<String, Object> secret(@Param("userId") long userId);

    int reset(@Param("secret") String secret, @Param("now") String now, @Param("userId") long userId);

    int insertDisabled(@Param("userId") long userId, @Param("secret") String secret, @Param("now") String now);

    int enable(@Param("now") String now, @Param("userId") long userId);

    int disable(@Param("now") String now, @Param("userId") long userId);
}
