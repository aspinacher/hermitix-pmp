package com.bb_docs.hermitix.orbit.auth.sso;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * SSO 的 **state**（防 CSRF / 回调伪造）：**无状态 HMAC 签名**，服务端不存状态。
 *
 * <p>格式：`base64url(payload) + "." + hex(HMAC-SHA256(secret, base64url(payload)))`，
 * <p>payload = `providerId|next|expiresAt(秒)`。回调时重算签名并校验未过期——签名对上才认。
 * 密钥用平台 JWT 密钥（与 {@code security.Captcha} 同一套无状态签名做法）。</p>
 */
public final class SsoState {

    private static final long TTL_SECONDS = 600;

    private SsoState() {
    }

    /** 校验后解出的信息：来源登录方式 id + 登录成功后要回的站内路径（可空）。 */
    public record Parsed(long providerId, String next) {
    }

    /** 生成 state（`next` 为登录后要回的站内路径，可空）。 */
    public static String issue(String secret, long providerId, String next) {
        long expiresAt = System.currentTimeMillis() / 1000 + TTL_SECONDS;
        String payload = providerId + "|" + (next == null ? "" : next) + "|" + expiresAt;
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        return encoded + "." + sign(secret, encoded);
    }

    /** 校验 state：签名对且未过期返回 {@link Parsed}，否则 null。 */
    public static Parsed verify(String secret, String state) {
        if (state == null) {
            return null;
        }
        int dot = state.indexOf('.');
        if (dot <= 0) {
            return null;
        }
        String encoded = state.substring(0, dot);
        String signature = state.substring(dot + 1);
        if (!sign(secret, encoded).equals(signature)) {
            return null;
        }
        String payload;
        try {
            payload = new String(Base64.getUrlDecoder().decode(encoded), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        String[] parts = payload.split("\\|", -1);
        if (parts.length != 3) {
            return null;
        }
        long expiresAt;
        long providerId;
        try {
            providerId = Long.parseLong(parts[0]);
            expiresAt = Long.parseLong(parts[2]);
        } catch (NumberFormatException ignored) {
            return null;
        }
        if (expiresAt < System.currentTimeMillis() / 1000) {
            return null;
        }
        return new Parsed(providerId, parts[1].isEmpty() ? null : parts[1]);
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
            throw new IllegalStateException("state 签名失败：" + error.getMessage(), error);
        }
    }
}
