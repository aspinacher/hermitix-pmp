package com.bb_docs.hermitix.orbit.security;

import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 二步验证的 TOTP（RFC 6238，H-5）——**纯 JDK**（`javax.crypto` HMAC-SHA1 + 自带 Base32），不引依赖。
 *
 * <p>与认证器 App（Google Authenticator / 1Password 等）互通：`secret` 用 **Base32**（RFC 4648）存，
 * 二维码内容就是 {@link #otpauthUrl}。默认 6 位、30 秒一步；校验容忍 **±1 个窗口**（时钟偏差）。</p>
 */
public final class Totp {

    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final int PERIOD_SECONDS = 30;
    private static final int DIGITS = 6;
    private static final SecureRandom RANDOM = new SecureRandom();

    private Totp() {
    }

    /** 生成一个新密钥（20 随机字节 → Base32）。 */
    public static String generateSecret() {
        byte[] bytes = new byte[20];
        RANDOM.nextBytes(bytes);
        return base32Encode(bytes);
    }

    /** 当前时刻的验证码（6 位）。 */
    public static String code(String base32Secret, long epochSeconds) {
        return hotp(base32Decode(base32Secret), epochSeconds / PERIOD_SECONDS, DIGITS);
    }

    /** 校验验证码：容忍前后各一个时间窗（共 3 个），抵消客户端时钟偏差。 */
    public static boolean verify(String base32Secret, String code, long epochSeconds) {
        if (code == null || !code.matches("\\d{" + DIGITS + "}")) {
            return false;
        }
        long counter = epochSeconds / PERIOD_SECONDS;
        byte[] key = base32Decode(base32Secret);
        for (long delta = -1; delta <= 1; delta++) {
            if (hotp(key, counter + delta, DIGITS).equals(code)) {
                return true;
            }
        }
        return false;
    }

    /** 认证器 App 扫码内容。 */
    public static String otpauthUrl(String issuer, String account, String base32Secret) {
        return "otpauth://totp/" + encode(issuer + ":" + account) + "?secret=" + base32Secret
                + "&issuer=" + encode(issuer) + "&period=" + PERIOD_SECONDS + "&digits=" + DIGITS;
    }

    /** RFC 4226 HOTP：HMAC-SHA1 + 动态截断，取 `digits` 位十进制。 */
    static String hotp(byte[] key, long counter, int digits) {
        byte[] data = ByteBuffer.allocate(8).putLong(counter).array();
        byte[] hash = hmacSha1(key, data);
        int offset = hash[hash.length - 1] & 0x0F;
        int binary = ((hash[offset] & 0x7F) << 24)
                | ((hash[offset + 1] & 0xFF) << 16)
                | ((hash[offset + 2] & 0xFF) << 8)
                | (hash[offset + 3] & 0xFF);
        int modulus = 1;
        for (int index = 0; index < digits; index++) {
            modulus *= 10;
        }
        String value = Integer.toString(binary % modulus);
        return "0".repeat(Math.max(0, digits - value.length())) + value;
    }

    /** Base32（RFC 4648，无填充）。 */
    static String base32Encode(byte[] data) {
        StringBuilder builder = new StringBuilder();
        int buffer = 0;
        int bitsLeft = 0;
        for (byte value : data) {
            buffer = (buffer << 8) | (value & 0xFF);
            bitsLeft += 8;
            while (bitsLeft >= 5) {
                builder.append(ALPHABET.charAt((buffer >> (bitsLeft - 5)) & 31));
                bitsLeft -= 5;
            }
        }
        if (bitsLeft > 0) {
            builder.append(ALPHABET.charAt((buffer << (5 - bitsLeft)) & 31));
        }
        return builder.toString();
    }

    /** Base32 解码（忽略大小写、空格与填充 `=`）。 */
    static byte[] base32Decode(String encoded) {
        String clean = encoded == null ? "" : encoded.trim().toUpperCase().replace("=", "").replace(" ", "");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int buffer = 0;
        int bitsLeft = 0;
        for (char character : clean.toCharArray()) {
            int value = ALPHABET.indexOf(character);
            if (value < 0) {
                continue;
            }
            buffer = (buffer << 5) | value;
            bitsLeft += 5;
            if (bitsLeft >= 8) {
                out.write((buffer >> (bitsLeft - 8)) & 0xFF);
                bitsLeft -= 8;
            }
        }
        return out.toByteArray();
    }

    private static byte[] hmacSha1(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            return mac.doFinal(data);
        } catch (Exception error) {
            throw new IllegalStateException("TOTP 计算失败：" + error.getMessage(), error);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
