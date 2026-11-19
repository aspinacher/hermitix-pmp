package com.bb_docs.hermitix.orbit.auth;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.data.LoginAttemptStore;
import com.bb_docs.hermitix.orbit.common.Timestamps;
import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.Map;

/**
 * 登录失败锁定（H-5）：同一用户名连续失败到阈值即锁定一段时间，防暴力破解。
 *
 * <p>计数落在内核表 `sys_login_attempt`（一用户名一行）。失败累加；到 {@code MAX_FAILS} 即锁
 * {@code LOCK_MINUTES} 分钟（并**清零计数**，锁过期后重新计）；登录成功即清零。锁定检查在认证前，
 * 拒绝时**不区分账号是否存在**（与「用户名或密码错误」同口径，避免账号枚举）。</p>
 */
final class LoginGuard {

    private static final int MAX_FAILS = 5;
    private static final int LOCK_MINUTES = 15;

    private LoginGuard() {
    }

    /** 已锁定则拒绝；username 为空时跳过。 */
    static void ensureNotLocked(ScriptContext ctx, String username) {
        if (username == null || username.isEmpty()) {
            return;
        }
        Map<String, Object> row = new LoginAttemptStore(ctx.db.database()).lockedUntil(username);
        if (row == null || row.get("lockedUntil") == null) {
            return;
        }
        // **先规范化再比**：MySQL 的 datetime 列回来是 LocalDateTime（toString 带 'T'），
        // 与 now() 的「带空格」格式直接比大小会恒判为「更大」→ 锁定永不过期（见 Timestamps#canonical）。
        if (Timestamps.canonical(row.get("lockedUntil")).compareTo(ctx.now()) > 0) {
            throw ApiException.business("登录失败次数过多，请 " + LOCK_MINUTES + " 分钟后再试");
        }
    }

    /** 该用户名当前的连续失败次数（无记录为 0）；达阈值后登录需图形验证码（H-5）。 */
    static int failureCount(ScriptContext ctx, String username) {
        if (username == null || username.isEmpty()) {
            return 0;
        }
        Map<String, Object> row = new LoginAttemptStore(ctx.db.database()).failCount(username);
        return row == null || row.get("failCount") == null ? 0 : ((Number) row.get("failCount")).intValue();
    }

    /** 记一次失败；到阈值即锁定（并清零计数）。 */
    static void recordFailure(ScriptContext ctx, String username) {
        if (username == null || username.isEmpty()) {
            return;
        }
        Map<String, Object> row = new LoginAttemptStore(ctx.db.database()).failCount(username);
        int fails = row == null || row.get("failCount") == null ? 0 : ((Number) row.get("failCount")).intValue();
        fails++;
        boolean lock = fails >= MAX_FAILS;
        String now = ctx.now();
        // 「锁定到」必须与 ctx.now() **同一时区/格式**，否则字符串比大小的锁定判断会错（故走 Timestamps）
        String lockedUntil = lock ? Timestamps.plusMinutes(LOCK_MINUTES) : null;
        int storedFails = lock ? 0 : fails;   // 锁定时清零，锁过期后重新计
        if (row == null) {
            new LoginAttemptStore(ctx.db.database()).insert(username, storedFails, lockedUntil, now);
        } else {
            new LoginAttemptStore(ctx.db.database()).update(storedFails, lockedUntil, now, username);
        }
    }

    /** 登录成功：清零。 */
    static void clear(ScriptContext ctx, String username) {
        if (username == null || username.isEmpty()) {
            return;
        }
        new LoginAttemptStore(ctx.db.database()).clear(username);
    }
}
