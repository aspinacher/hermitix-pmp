package com.bb_docs.hermitix.orbit.security;

import at.favre.lib.crypto.bcrypt.BCrypt;

/**
 * 密码哈希（bcrypt）。
 *
 * <p>用 `at.favre.lib:bcrypt` 而不是自己写——密码学上「别自己发明」是硬规矩，Spring 时代的
 * `BCryptPasswordEncoder` 换掉、算法本身不动。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class PasswordHasher {

    /** bcrypt 代价因子：默认 10，兼顾安全与登录耗时 */
    private static final int COST = 10;

    /** 生成哈希（同一口令每次结果不同，因为自带随机盐）。 */
    public String hash(String rawPassword) {
        return BCrypt.withDefaults().hashToString(COST, rawPassword.toCharArray());
    }

    /** 校验口令；哈希为空时直接判否（避免把 null 传进库）。 */
    public boolean matches(String rawPassword, String hashed) {
        if (rawPassword == null || rawPassword.isEmpty() || hashed == null || hashed.isEmpty()) {
            return false;
        }
        return BCrypt.verifyer().verify(rawPassword.toCharArray(), hashed).verified;
    }
}
