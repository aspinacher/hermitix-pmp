package com.bb_docs.hermitix.orbit.security;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 图形验证码的**无状态**实现（H-5 余项）：登录失败达阈值后加一道人机校验。
 *
 * <p>不做图片（避免引图形库）：出一道**两位整数加法**题（`3 + 5 = ?`），把答案与过期时刻**签名**成 token——
 * `token = 过期时刻 + "." + hex(HMAC(secret, 答案 + ":" + 过期时刻))`。**token 不含答案本身**（只有签名），
 * 校验时用提交的答案重算签名比对即可：签名对上 = 答案对 + 未过期。因此**服务端无需存状态**。</p>
 */
public final class Captcha {

    /** 登录失败达到这个次数后，登录需要图形验证码。 */
    public static final int AFTER_FAILURES = 3;
    private static final long TTL_SECONDS = 300;
    private static final SecureRandom RANDOM = new SecureRandom();

    private Captcha() {
    }

    /** 一道题：给前端的 token 与题面。 */
    public record Challenge(String token, String question) {
    }

    /** 出新题（签名密钥用平台密钥）。 */
    public static Challenge issue(String secret) {
        int left = 1 + RANDOM.nextInt(9);
        int right = 1 + RANDOM.nextInt(9);
        long expiresAt = System.currentTimeMillis() / 1000 + TTL_SECONDS;
        String token = expiresAt + "." + sign(secret, (left + right) + ":" + expiresAt);
        return new Challenge(token, left + " + " + right + " = ?");
    }

    /** 校验：答案对且未过期。 */
    public static boolean verify(String secret, String token, String answer) {
        if (token == null || answer == null) {
            return false;
        }
        int dot = token.indexOf('.');
        if (dot <= 0) {
            return false;
        }
        String expiresPart = token.substring(0, dot);
        String signature = token.substring(dot + 1);
        long expiresAt;
        try {
            expiresAt = Long.parseLong(expiresPart);
        } catch (NumberFormatException ignored) {
            return false;
        }
        if (expiresAt < System.currentTimeMillis() / 1000) {
            return false;
        }
        String expected = sign(secret, answer.trim() + ":" + expiresAt);
        return expected.equals(signature);
    }

    private static String sign(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                hex.append(Character.forDigit((value >> 4) & 0xF, 16)).append(Character.forDigit(value & 0xF, 16));
            }
            return hex.toString();
        } catch (Exception error) {
            throw new IllegalStateException("验证码签名失败：" + error.getMessage(), error);
        }
    }
}
