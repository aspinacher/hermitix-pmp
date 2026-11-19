package com.bb_docs.hermitix.orbit.store;

import org.apache.ibatis.annotations.Param;

import java.util.Map;

/** SSO 身份绑定（{@code sys_user_identity}：provider × external_id → user）MyBatis mapper（收敛 B3a）。 */
public interface SsoIdentityMapper {

    Map<String, Object> userId(@Param("providerId") long providerId, @Param("externalId") String externalId);

    Map<String, Object> userIdRaw(@Param("providerId") long providerId, @Param("externalId") String externalId);

    int insert(@Param("providerId") long providerId, @Param("externalId") String externalId,
               @Param("userId") long userId, @Param("now") String now);
}
