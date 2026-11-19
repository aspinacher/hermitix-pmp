package com.bb_docs.hermitix.orbit.security;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TOTP（RFC 6238，H-5）的**正确性**：用 RFC 附录 B 的官方向量钉住算法，再验 Base32 往返与容差窗口。
 *
 * <p>向量密钥是 ASCII `12345678901234567890`（SHA1），输出 8 位。生产用 6 位、30 秒一步。</p>
 *
 * @author aspinacher
 * @since 2026-10-12
 */
class TotpTests {

    /** RFC 6238 附录 B：密钥 ASCII "12345678901234567890"。 */
    private static final byte[] RFC_KEY = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);

    @Test
    void matchesRfc6238Vectors() {
        // {epoch 秒, 期望 8 位码}——counter = epoch / 30
        long[][] vectors = {
                {59L, 94287082L},
                {1111111109L, 7081804L},
                {1111111111L, 14050471L},
                {1234567890L, 89005924L},
                {2000000000L, 69279037L},
                {20000000000L, 65353130L},
        };
        for (long[] vector : vectors) {
            long counter = vector[0] / 30;
            assertEquals(String.format("%08d", vector[1]), Totp.hotp(RFC_KEY, counter, 8),
                    "epoch=" + vector[0]);
        }
    }

    @Test
    void base32RoundTrips() {
        byte[] data = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
        String encoded = Totp.base32Encode(data);
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", encoded, "RFC 4648 已知向量");
        assertTrue(java.util.Arrays.equals(data, Totp.base32Decode(encoded)), "解码应还原");
        // 容忍小写与填充
        assertTrue(java.util.Arrays.equals(data, Totp.base32Decode(encoded.toLowerCase() + "====")));
    }

    @Test
    void generatedSecretIsUsableAndSixDigits() {
        String secret = Totp.generateSecret();
        assertFalse(secret.isEmpty());
        String code = Totp.code(secret, 1_700_000_000L);
        assertTrue(code.matches("\\d{6}"), "6 位数字：" + code);
        assertTrue(code.equals(Totp.code(secret, 1_700_000_000L)), "同窗口内应稳定");
    }

    @Test
    void verifyAcceptsNeighbouringWindowOnly() {
        String secret = Totp.generateSecret();
        long now = 1_700_000_000L;
        long step = 30;
        assertTrue(Totp.verify(secret, Totp.code(secret, now), now));
        assertTrue(Totp.verify(secret, Totp.code(secret, now - step), now), "前一窗口应容忍（时钟偏差）");
        assertTrue(Totp.verify(secret, Totp.code(secret, now + step), now), "后一窗口应容忍");
        assertFalse(Totp.verify(secret, Totp.code(secret, now - 2 * step), now), "更早的窗口不接受");
        assertFalse(Totp.verify(secret, "000000", now - 1_000_000L), "离谱的码不接受");
        assertFalse(Totp.verify(secret, "abc", now), "非数字不接受");
    }

    @Test
    void otpauthUrlIsScannable() {
        String secret = Totp.generateSecret();
        String url = Totp.otpauthUrl("Hermitix", "alice@example.com", secret);
        assertTrue(url.startsWith("otpauth://totp/"));
        assertTrue(url.contains("secret=" + secret));
        assertTrue(url.contains("issuer=Hermitix"));
        assertTrue(url.contains("digits=6"));
    }
}
