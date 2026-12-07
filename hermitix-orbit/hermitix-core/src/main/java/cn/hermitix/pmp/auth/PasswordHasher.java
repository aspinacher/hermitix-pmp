package cn.hermitix.pmp.auth;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * 口令凭据哈希（FR-M01 口令登录的最底层安全原语）。
 *
 * <p>用 JDK 内置 PBKDF2WithHmacSHA256，不引外部加密库：同等盐、同轮数必然复现同一哈希，
 * 不同盐必然不同哈希；常量时间比对，禁时序侧信道。派生格式 {@code pbkdf2-sha256$iterations$salt$hash}
 * （三段 Base64 无填充，便于入库与日志安全展示——禁存明文、禁可逆）。
 */
public final class PasswordHasher {
    public static final String ALGORITHM = "PBKDF2WithHmacSHA256";
    public static final int DEFAULT_ITERATIONS = 210_000;
    public static final int SALT_BYTES = 16;
    public static final int KEY_BITS = 256;
    private static final String PREFIX = "pbkdf2-sha256";

    private final int iterations;
    private final SecureRandom random;

    public PasswordHasher() {
        this(DEFAULT_ITERATIONS);
    }

    public PasswordHasher(int iterations) {
        if (iterations < 1_000) {
            throw new IllegalArgumentException("iterations too low: " + iterations);
        }
        this.iterations = iterations;
        this.random = new SecureRandom();
    }

    /** 生成含随机盐的新凭据串。同一明文两次调用结果必不同（盐不同）。 */
    public String hash(String plain) {
        byte[] salt = new byte[SALT_BYTES];
        random.nextBytes(salt);
        return derive(plain, salt, iterations);
    }

    /** 校验：明码+已存凭据串→是否匹配。任何格式异常一律 false（fail-closed：禁把解析错误当不匹配外泄）。 */
    public boolean verify(String plain, String stored) {
        if (plain == null || stored == null) {
            return false;
        }
        String[] parts = stored.split("\\$", -1);
        if (parts.length != 4 || !PREFIX.equals(parts[0])) {
            return false;
        }
        try {
            int iterations = Integer.parseInt(parts[1]);
            byte[] salt = Base64.getUrlDecoder().decode(parts[2]);
            byte[] expected = Base64.getUrlDecoder().decode(parts[3]);
            byte[] actual = pbkdf2(plain, salt, iterations, expected.length * 8);
            return MessageDigest.isEqual(expected, actual);
        } catch (IllegalArgumentException | GeneralSecurityException exception) {
            return false;
        }
    }

    private static String derive(String plain, byte[] salt, int iterations) {
        byte[] hash;
        try {
            hash = pbkdf2(plain, salt, iterations, KEY_BITS);
        } catch (GeneralSecurityException exception) {
            // 哈希派生失败＝配置/算法环境异常（fail-closed：禁回落弱哈希）
            throw new IllegalStateException("PBKDF2 derivation failed", exception);
        }
        return PREFIX + "$" + iterations + "$"
                + Base64.getUrlEncoder().withoutPadding().encodeToString(salt) + "$"
                + Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
    }

    private static byte[] pbkdf2(String plain, byte[] salt, int iterations, int keyBits)
            throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(
                plain.toCharArray(), salt, iterations, keyBits);
        try {
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    /** 禁实例化外泄；封顶 API 面。 */
    public int iterations() {
        return iterations;
    }

    /** 常量时间比较兜底工具（调用方持裸字节时用）。 */
    public static boolean slowEquals(byte[] left, byte[] right) {
        if (left == null || right == null) {
            return false;
        }
        return MessageDigest.isEqual(left, right);
    }

    /** 内部自检用（禁生产依赖）。 */
    static boolean sameSaltReproducibleForTest(String plain, byte[] salt, int iterations, String stored) {
        return Arrays.equals(derive(plain, salt, iterations).getBytes(StandardCharsets.UTF_8),
                stored.getBytes(StandardCharsets.UTF_8));
    }
}
