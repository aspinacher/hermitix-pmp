package com.bb_docs.hermitix.orbit.security;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 图形验证码的**无状态签名**（H-5）：答案对 + 未过期才过；改签名 / 过期 / 答错都拒。
 *
 * @author aspinacher
 * @since 2026-10-12
 */
class CaptchaTests {

    private static final String SECRET = "test-secret";

    @Test
    void correctAnswerPasses() {
        Captcha.Challenge challenge = Captcha.issue(SECRET);
        assertTrue(challenge.question().matches("\\d+ \\+ \\d+ = \\?"), "题面形如 `a + b = ?`");
        assertTrue(Captcha.verify(SECRET, challenge.token(), answerOf(challenge.question())));
    }

    @Test
    void wrongAnswerRejected() {
        Captcha.Challenge challenge = Captcha.issue(SECRET);
        int answer = Integer.parseInt(answerOf(challenge.question()));
        assertFalse(Captcha.verify(SECRET, challenge.token(), String.valueOf(answer + 1)));
        assertFalse(Captcha.verify(SECRET, challenge.token(), null));
    }

    @Test
    void tamperedTokenRejected() {
        Captcha.Challenge challenge = Captcha.issue(SECRET);
        String good = answerOf(challenge.question());
        // 末位换成**另一个**hex 字符（若末位本就是 '0' 则换 '1'）——否则「篡改」有时是原地不动，用例会假失败
        String head = challenge.token().substring(0, challenge.token().length() - 1);
        String last = challenge.token().substring(challenge.token().length() - 1);
        String tampered = head + ("0".equals(last) ? "1" : "0");
        assertFalse(Captcha.verify(SECRET, tampered, good), "签名被改应拒");
        assertFalse(Captcha.verify("another-secret", challenge.token(), good), "换密钥应拒");
        assertFalse(Captcha.verify(SECRET, "garbage", good), "格式不对应拒");
    }

    @Test
    void expiredTokenRejected() {
        long past = System.currentTimeMillis() / 1000 - 10;
        String answer = "7";
        // 用同算法造一个「签名正确但已过期」的 token
        String token = past + "." + hexHmac(SECRET, answer + ":" + past);
        assertFalse(Captcha.verify(SECRET, token, answer), "过期应拒");
    }

    /** 从题面算答案（`3 + 5 = ?` → 8）。 */
    private static String answerOf(String question) {
        String[] parts = question.replace("?", "").split("\\+");
        return String.valueOf(Integer.parseInt(parts[0].trim()) + Integer.parseInt(parts[1].replace("=", "").trim()));
    }

    private static String hexHmac(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte value : digest) {
                hex.append(String.format("%02x", value & 0xFF));
            }
            return hex.toString();
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }
}
