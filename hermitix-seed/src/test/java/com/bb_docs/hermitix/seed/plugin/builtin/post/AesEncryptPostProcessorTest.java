package com.bb_docs.hermitix.seed.plugin.builtin.post;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AES-GCM 加密后处理（docs/31 #28、docs/32 MDU-12）。
 *
 * <p>验收：**JDK 能解回来**（互操作，256 位 GCM 标签 128 位）、同口令同明文
 * 逐字节一致（盐/IV 确定性而非 SecureRandom——复现性红线）、明文被删、
 * 口令缺失报错点名环境变量。
 */
class AesEncryptPostProcessorTest {

    private static final String PWD = "hermitix-seed-test-pass";

    private static final String PWD_ORIGIN = "HERMITIX_TEST_PWD";

    /** JDK 侧解密回读（独立路径验证互操作）。 */
    private static byte[] decrypt(Path enc, String password) throws Exception {
        byte[] all = Files.readAllBytes(enc);
        byte[] salt = new byte[16];
        byte[] iv = new byte[12];
        System.arraycopy(all, 0, salt, 0, 16);
        System.arraycopy(all, 16, iv, 0, 12);
        SecretKeyFactory f = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        SecretKey key = new SecretKeySpec(f.generateSecret(
                new PBEKeySpec(password.toCharArray(), salt, 600_000, 256)).getEncoded(), "AES");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
        return cipher.doFinal(all, 28, all.length - 28);
    }

    @Test
    void encryptsThenJdkDecryptsRoundTrip(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("订单.csv");
        Files.writeString(file, "单号,金额\n0001,10.00\n", java.nio.charset.StandardCharsets.UTF_8);
        setPwd();
        java.util.Map<String, Object> opts = new java.util.HashMap<>();
        opts.put("passwordEnv", PWD_ORIGIN);
        List<Path> created = new AesEncryptPostProcessor()
                .process(dir, List.of(file), opts);

        assertEquals(1, created.size());
        Path enc = created.get(0);
        assertEquals("订单.csv.enc", enc.getFileName().toString());
        assertFalse(Files.exists(file), "明文应被删除（keepPlain 默认 false）");

        byte[] plain = decrypt(enc, PWD);
        assertEquals("单号,金额\n0001,10.00\n", new String(plain, java.nio.charset.StandardCharsets.UTF_8),
                "JDK 解密回读应与原文一致");
        // 密文头部 = 盐16 + IV12
        assertEquals(16 + 12 + plain.length + 16, Files.size(enc), "enc = 头28 + 密文 + GCM标签16");
    }

    /** 同口令同明文同文件名：两次加密逐字节一致（盐/IV 确定性派生）。 */
    @Test
    void deterministicWithSamePassword(@TempDir Path dir) throws Exception {
        setPwd();
        java.util.Map<String, Object> opts = new java.util.HashMap<>();
        opts.put("passwordEnv", PWD_ORIGIN);
        byte[] first;
        byte[] second;
        {
            Path a = dir.resolve("same.csv");
            Files.writeString(a, "same-content", java.nio.charset.StandardCharsets.UTF_8);
            first = Files.readAllBytes(new AesEncryptPostProcessor()
                    .process(dir, List.of(a), opts).get(0));
        }
        {
            Path a = dir.resolve("same.csv");   // 同名同内容再跑一次
            Files.writeString(a, "same-content", java.nio.charset.StandardCharsets.UTF_8);
            second = Files.readAllBytes(new AesEncryptPostProcessor()
                    .process(dir, List.of(a), opts).get(0));
        }
        assertTrue(java.util.Arrays.equals(first, second),
                "同口令同明文同文件名应逐字节一致（盐/IV 确定性派生，"
                        + "若用 SecureRandom 则两次必不同，replay 永远红）");
    }

    /** 缺 passwordEnv：报错点名，不静默空口令。 */
    @Test
    void missingPasswordEnvFailsLoudly(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("x.csv");
        Files.writeString(file, "x", java.nio.charset.StandardCharsets.UTF_8);
        setPwd();
        java.util.Map<String, Object> opts = new java.util.HashMap<>();
        opts.put("passwordEnv", "HERMITIX_NOT_SET_VAR_XYZ");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new AesEncryptPostProcessor().process(dir, List.of(file), opts));
        assertTrue(e.getMessage().contains("HERMITIX_NOT_SET_VAR_XYZ"),
                "报错要点名环境变量：" + e.getMessage());
    }

    /** keepPlain=true：明文保留。 */
    @Test
    void keepPlainKeepsOriginal(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("y.csv");
        Files.writeString(file, "y", java.nio.charset.StandardCharsets.UTF_8);
        setPwd();
        java.util.Map<String, Object> opts = new java.util.HashMap<>();
        opts.put("passwordEnv", PWD_ORIGIN);
        opts.put("keepPlain", "true");
        new AesEncryptPostProcessor().process(dir, List.of(file), opts);
        assertTrue(Files.exists(file), "keepPlain=true 应保留明文");
        assertTrue(Files.exists(dir.resolve("y.csv.enc")));
    }

    /**
     * 口令经系统属性注入（{@code -D<envName>=…}，处理器对它的兜底支持）——
     * 比反射改 ProcessEnvironment 干净：JDK 25 模块系统下那条路已被拦住，
     * 而「-D 通道」本身对 Windows/CI 用户就是真实可用特性（docs/31 #28）。
     */
    private static void setPwd() {
        if (System.getProperty(PWD_ORIGIN) == null) {
            System.setProperty(PWD_ORIGIN, PWD);
        }
    }
}
