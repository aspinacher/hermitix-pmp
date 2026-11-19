package com.bb_docs.hermitix.orbit.auth.sso;

import com.bb_docs.hermitix.orbit.data.UserStore;
import com.bb_docs.hermitix.orbit.data.SsoIdentityStore;
import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Map;

/**
 * SSO 用户**落库**：把外部身份映射到**真实 `sys_user` 行**（令牌的 subject 必须是它）。
 *
 * <p>顺序：① `sys_user_identity` 命中即用；② 按**用户名 / 邮箱**找已有用户；③ 仍无且允许自动建号时新建
 * （随机口令、`enabled=1`、不给角色——由管理员事后授权）；④ 建号后写一条身份链接，避免下次重复建。</p>
 */
final class SsoUserService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private SsoUserService() {
    }

    /** 解析结果：本地用户 id 与用户名。 */
    record Resolved(long userId, String username) {
    }

    /**
     * 解析 / 建立本地用户；失败返回 null。
     *
     * @param externalId 外部唯一 id（NameID / openid / userid…）
     */
    static Resolved resolve(ScriptContext ctx, long providerId, String externalId,
                            String username, String email, boolean autoCreate) {
        if (externalId == null || externalId.isEmpty()) {
            return null;
        }
        // ① 已链接
        Map<String, Object> linked = new SsoIdentityStore(ctx.db.database()).userId(providerId, externalId);
        if (linked != null) {
            return fromUser(ctx, ((Number) linked.get("userId")).longValue());
        }
        // ② 按用户名 / 邮箱找已有用户
        Map<String, Object> existing = null;
        if (username != null && !username.isEmpty()) {
            existing = new UserStore(ctx.db.database()).idByUsername(username);
        }
        if (existing == null && email != null && !email.isEmpty()) {
            existing = new UserStore(ctx.db.database()).idByEmail(email);
        }
        if (existing != null) {
            long userId = ((Number) existing.get("id")).longValue();
            link(ctx, providerId, externalId, userId);
            return fromUser(ctx, userId);
        }
        // ③ 自动建号
        if (!autoCreate) {
            return null;
        }
        String name = normalizeUsername(ctx, username, email, externalId);
        String now = ctx.now();
        String randomPassword = ctx.hashPassword(Long.toHexString(RANDOM.nextLong()) + Long.toHexString(RANDOM.nextLong()));
        long id = new UserStore(ctx.db.database()).register(name, randomPassword, name, email, now, null);
        link(ctx, providerId, externalId, id);
        return new Resolved(id, name);
    }

    /** 本地用户是否已开启二步验证（开了就**不用 SSO 放行**，避免降级）。 */
    static boolean totpEnabled(ScriptContext ctx, long userId) {
        Map<String, Object> row = new com.bb_docs.hermitix.orbit.data.TotpStore(ctx.db.database()).enabled(userId);
        return row != null && row.get("enabled") != null && !"0".equals(String.valueOf(row.get("enabled")));
    }

    private static Resolved fromUser(ScriptContext ctx, long userId) {
        Map<String, Object> user = new UserStore(ctx.db.database()).usernameEnabledById(userId);
        if (user == null || "0".equals(String.valueOf(user.get("enabled")))) {
            return null;   // 用户被删 / 被停用
        }
        return new Resolved(userId, String.valueOf(user.get("username")));
    }

    private static void link(ScriptContext ctx, long providerId, String externalId, long userId) {
        SsoIdentityStore identities = new SsoIdentityStore(ctx.db.database());
        if (identities.userIdRaw(providerId, externalId) == null) {
            identities.insert(providerId, externalId, userId, ctx.now());
        }
    }

    /** 归一化用户名：候选（用户名→邮箱前缀→externalId 前缀），去非法字符，重名追加后缀。 */
    private static String normalizeUsername(ScriptContext ctx, String username, String email, String externalId) {
        String candidate = username;
        if (candidate == null || candidate.isEmpty()) {
            candidate = email != null && email.contains("@") ? email.substring(0, email.indexOf('@')) : externalId;
        }
        candidate = candidate.replaceAll("[^A-Za-z0-9_.\\-]", "");
        if (candidate.isEmpty()) {
            candidate = "sso-user";
        }
        if (candidate.length() > 48) {
            candidate = candidate.substring(0, 48);
        }
        String name = candidate;
        int suffix = 1;
        com.bb_docs.hermitix.orbit.data.UserStore users = new com.bb_docs.hermitix.orbit.data.UserStore(ctx.db.database());
        while (users.idByUsername(name) != null) {
            name = candidate + "-" + (suffix++);
        }
        return name;
    }
}
