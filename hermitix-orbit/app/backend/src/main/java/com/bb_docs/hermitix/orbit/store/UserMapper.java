package com.bb_docs.hermitix.orbit.store;

import org.apache.ibatis.annotations.Param;

import java.util.List;
import java.util.Map;

/** 用户域（{@code sys_user}/{@code sys_user_role}）MyBatis mapper（收敛 B4a）。 */
public interface UserMapper {

    Map<String, Object> byUsername(@Param("username") String username);

    long count();

    Map<String, Object> idByUsername(@Param("username") String username);

    Map<String, Object> idById(@Param("id") long id);

    Map<String, Object> byId(@Param("id") long id);

    Map<String, Object> idByEmail(@Param("email") String email);

    Map<String, Object> usernameEnabledById(@Param("id") long id);

    long countById(@Param("id") long id);

    List<String> usernames();

    List<String> roles(@Param("userId") long userId);

    long insert(UserInsert row);

    int insertRole(@Param("userId") long userId, @Param("role") String role);

    int updatePassword(@Param("password") String password, @Param("tokenEpoch") long tokenEpoch,
                       @Param("now") String now, @Param("id") long id);

    int updateProfile(@Param("nickname") String nickname, @Param("email") String email,
                      @Param("phone") String phone, @Param("department") String department,
                      @Param("avatar") String avatar, @Param("now") String now, @Param("id") long id);
}
