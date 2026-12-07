package cn.hermitix.pmp.auth;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.util.Base64;

/**
 * TOTP 一次性口令校验（RFC 6238，FR-M01「口令＋TOTP」第二因子）。
 *
 * <p>用 JDK 内置 HmacSHA1 实现，不引外部库步长 30 秒、偏差窗口 ±1 step（默认）；
 * 密钥以 Base64 字节承载（封装层负责从用户密钥材料安全导入，禁明文落库）。
 * 校验用常量时间比对；任何输入异常（null/空码/非法Base64）一律 false——fail-closed，
 * 禁把「码格式错」与「码不对」区分外泄。
 */
public final class TotpVerifier {
    public static final int DEFAULT_STEP_SECONDS = 30;
    public static final int DEFAULT_DIGITS = 6;
    public static final int DEFAULT_WINDOW = 1;
    private static final String ALGORITHM = "HmacSHA1";

    private final int stepSeconds;
    private final int digits;
    private final int window;
    private final java.util.function.Supplier<Instant> clock;

    public TotpVerifier() {
        this(DEFAULT_STEP_SECONDS, DEFAULT_DIGITS, DEFAULT_WINDOW, Instant::now);
    }

    public TotpVerifier(int stepSeconds, int digits, int window, java.util.function.Supplier<Instant> clock) {
        if (stepSeconds < 1) {
            throw new IllegalArgumentException("stepSeconds must be >= 1: " + stepSeconds);
        }
        if (digits < 6 || digits > 10) {
            throw new IllegalArgumentException("digits must be in [6,10]: " + digits);
        }
        if (window < 0) {
            throw new IllegalArgumentException("window must be >= 0: " + window);
        }
        this.stepSeconds = stepSeconds;
        this.digits = digits;
        this.window = window;
        this.clock = clock;
    }

    /** 当前时刻是否接受该一次性码。 */
    public boolean verify(String code, String secretBase64) {
        return verifyAt(code, secretBase64, clock.get());
    }

    /** 指定时刻是否接受该一次性码（窗口内任一 step 命中即通过）。 */
    public boolean verifyAt(String code, String secretBase64, Instant at) {
        if (code == null || secretBase64 == null || at == null) {
            return false;
        }
        String trimmed = code.trim();
        if (trimmed.length() != digits) {
            return false;
        }
        byte[] secret = decodeSecret(secretBase64);
        if (secret == null) {
            return false;
        }
        byte[] given;
        try {
            given = decodeDecimal(trimmed, digits);
        } catch (IllegalArgumentException exception) {
            return false;
        }
        long counter = at.getEpochSecond() / stepSeconds;
        for (long offset = -window; offset <= window; offset++) {
            if (slowEquals(given, totpAt(secret, counter + offset))) {
                return true;
            }
        }
        return false;
    }

    /** 生成指定 counter 的码（自检/演示用，禁当生产校验路径）。 */
    public String codeAt(String secretBase64, long counter) {
        byte[] secret = decodeSecret(secretBase64);
        if (secret == null) {
            throw new IllegalArgumentException("secret is not valid Base64");
        }
        byte[] code = totpAt(secret, counter);
        return String.format("%0" + digits + "d", toInt(code));
    }

    private byte[] totpAt(byte[] secret, long counter) {
        byte[] data = new byte[8];
        long value = counter;
        for (int i = 7; i >= 0; i--) {
            data[i] = (byte) (value & 0xFF);
            value >>>= 8;
        }
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret, ALGORITHM));
            byte[] digest = mac.doFinal(data);
            int offset = digest[digest.length - 1] & 0x0F;
            int binary = ((digest[offset] & 0x7F) << 24)
                    | ((digest[offset + 1] & 0xFF) << 16)
                    | ((digest[offset + 2] & 0xFF) << 8)
                    | (digest[offset + 3] & 0xFF);
            byte[] out = new byte[digits];
            int value2 = binary;
            for (int i = digits - 1; i >= 0; i--) {
                out[i] = (byte) (value2 % 10);
                value2 /= 10;
            }
            return out;
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("TOTP HMAC failure", exception);
        }
    }

    private static byte[] decodeDecimal(String code, int digits) {
        byte[] out = new byte[digits];
        for (int i = 0; i < digits; i++) {
            char c = code.charAt(i);
            if (c < '0' || c > '9') {
                throw new IllegalArgumentException("non-decimal TOTP code");
            }
            out[i] = (byte) (c - '0');
        }
        return out;
    }

    private static int toInt(byte[] digits) {
        int value = 0;
        for (byte digit : digits) {
            value = value * 10 + (digit & 0xFF);
        }
        return value;
    }

    private static byte[] decodeSecret(String secretBase64) {
        try {
            byte[] decoded = Base64.getDecoder().decode(secretBase64);
            if (decoded.length < 10) {
                return null;
            }
            return decoded;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static boolean slowEquals(byte[] left, byte[] right) {
        if (left.length != right.length) {
            return false;
        }
        return MessageDigest.isEqual(left, right);
    }
}
