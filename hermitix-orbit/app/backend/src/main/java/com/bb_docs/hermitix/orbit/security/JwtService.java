package com.bb_docs.hermitix.orbit.security;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import java.nio.charset.StandardCharsets;
import java.util.Date;

/**
 * JWT 的签发与校验（HS256）。
 *
 * <p>用 nimbus 而不是自己拼 base64——签名与校验的边界条件（过期、算法混淆）不自己发明。
 * 密钥不足 32 字节直接拒绝启动：HS256 的密钥短于摘要长度会显著削弱安全性。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class JwtService {

    private final byte[] secret;
    private final long ttlSeconds;

    public JwtService(String secretText, long ttlSeconds) {
        this.secret = secretText == null ? null : secretText.getBytes(StandardCharsets.UTF_8);
        this.ttlSeconds = ttlSeconds;
        if (this.secret == null || this.secret.length < 32) {
            throw new IllegalArgumentException("JWT 密钥至少 32 字节，请用环境变量 JWT_SECRET 覆盖");
        }
    }

    /** 有效期（秒），登录响应里回给前端用。 */
    public long getTtlSeconds() {
        return ttlSeconds;
    }

    /** 为某个用户签发访问令牌。 */
    public String issue(long userId, String username) {
        Date now = new Date();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(String.valueOf(userId))
                .claim("username", username)
                .issueTime(now)
                .expirationTime(new Date(now.getTime() + ttlSeconds * 1000L))
                .build();
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), claims);
            jwt.sign(new MACSigner(secret));
            return jwt.serialize();
        } catch (Exception ex) {
            throw new IllegalStateException("签发令牌失败：" + ex.getMessage(), ex);
        }
    }

    /**
     * 校验令牌并取回声明。
     *
     * @param token 访问令牌
     * @return 有效返回声明，无效 / 过期 / 被篡改返回 null
     */
    public JWTClaimsSet verify(String token) {
        if (token == null || token.isEmpty()) {
            return null;
        }
        try {
            SignedJWT jwt = SignedJWT.parse(token);
            if (!jwt.verify(new MACVerifier(secret))) {
                return null;
            }
            JWTClaimsSet claims = jwt.getJWTClaimsSet();
            Date expiration = claims.getExpirationTime();
            if (expiration == null || expiration.before(new Date())) {
                return null;
            }
            return claims;
        } catch (Exception ignored) {
            // 解析失败一律按「无效令牌」处理，不把内部异常暴露给调用方
            return null;
        }
    }
}
