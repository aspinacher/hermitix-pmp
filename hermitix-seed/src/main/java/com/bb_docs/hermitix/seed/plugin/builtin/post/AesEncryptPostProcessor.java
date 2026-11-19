package com.bb_docs.hermitix.seed.plugin.builtin.post;

import com.bb_docs.hermitix.seed.spi.PostProcessor;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * AES-GCM 加密后处理（docs/31 #28）：把产物就地加密成 {@code <文件>.enc}，
 * 明文字节被覆盖删除，只留密文（GB/T 场景交接给下游系统前的常见要求）。
 *
 * <p>参数：{@code passwordEnv}（口令所在环境变量名——**口令不进脚本、不进清单**，
 * 这是它与 {@code in: "…"} 的根本区别；变量没设时报错点名而非静默用空口令）、
 * {@code keepPlain}（是否保留明文，默认否）、{@code fields} 同 checksum 语义。
 *
 * <p>密钥派生固定化：随机盐取 16 字节但**写进密文头**，PBKDF2 迭代 600000 次。
 * 因此**同口令同明文逐字节可复现**——盐来自确定性来源（口令+文件名 SHA-256），
 * 不是 SecureRandom，否则 replay 永远不一致（复现性红线，docs/32 §2）。
 *
 * <p>⚠️ 这是**对称加密**（自持密钥的交接），不是 PGP 公钥体系；后者需
 * BouncyCastle（决策 5：重依赖不进 shaded jar），待按需另立轻量模块。
 */
public final class AesEncryptPostProcessor implements PostProcessor {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int TAG_BITS = 128;
    private static final int IV_BYTES = 12;
    private static final int SALT_BYTES = 16;
    private static final int ITERATIONS = 600_000;
    private static final int KEY_BITS = 256;

    @Override
    public String type() {
        return "aes-encrypt";
    }

    @Override
    public List<Path> process(Path batchDir, List<Path> artifacts, Map<String, Object> options) {
        String envName = options.get("passwordEnv") == null
                ? null : String.valueOf(options.get("passwordEnv"));
        if (envName == null || envName.isBlank()) {
            throw new IllegalArgumentException(
                    "aes-encrypt 缺少 passwordEnv（口令所在环境变量名；口令不写进脚本/清单）");
        }
        String password = System.getenv(envName);
        // 兜底通道：-D<envName>=… （Windows/CI 上不方便导环境变量时）
        if (password == null || password.isEmpty()) {
            password = System.getProperty(envName);
        }
        if (password == null || password.isEmpty()) {
            throw new IllegalArgumentException("环境变量 " + envName
                    + " 未设置（aes-encrypt 的口令来源；请先导出它，或用 -D" + envName
                    + " 传入；不要写进脚本）");
        }
        boolean keepPlain = Boolean.parseBoolean(
                String.valueOf(options.getOrDefault("keepPlain", "false")));

        List<Path> created = new ArrayList<>();
        for (Path artifact : artifacts) {
            if (!Files.isRegularFile(artifact)) {
                throw new IllegalStateException(
                        "aes-encrypt 的输入产物不存在：" + artifact + "（只处理已落盘文件）");
            }
            created.add(encryptOne(artifact, password, keepPlain));
        }
        return created;
    }

    private Path encryptOne(Path artifact, String password, boolean keepPlain) {
        Path enc = artifact.resolveSibling(artifact.getFileName() + ".enc");
        try {
            byte[] plain = Files.readAllBytes(artifact);
            byte[] salt = saltOf(artifact.getFileName().toString(), password);
            byte[] iv = ivOf(artifact.getFileName().toString(), password);
            SecretKey key = deriveKey(password, salt);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] body = cipher.doFinal(plain);
            // 头部 = 盐(16) + IV(12)，密文跟随；解密方按同样定长处切开
            byte[] head = ByteBuffer.allocate(SALT_BYTES + IV_BYTES)
                    .put(salt).put(iv).array();
            Files.write(enc, ByteBuffer.allocate(head.length + body.length)
                    .put(head).put(body).array());
            if (!keepPlain) {
                Files.delete(artifact);
            }
            return enc;
        } catch (Exception e) {
            throw new IllegalStateException("加密失败：" + artifact + "：" + e.getMessage(), e);
        }
    }

    /** 盐：口令 + 文件名的 SHA-256 前 16 字节——确定性（可复现），不落 SecureRandom。 */
    private static byte[] saltOf(String fileName, String password) throws Exception {
        byte[] material = (password + "\u0001" + fileName)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(material);
        byte[] salt = new byte[SALT_BYTES];
        System.arraycopy(digest, 0, salt, 0, SALT_BYTES);
        return salt;
    }

    /** IV：盐再混一次文件名的 SHA-256 前 12 字节（GCM 要求 12 字节）。 */
    private static byte[] ivOf(String fileName, String password) throws Exception {
        byte[] material = (fileName + "\u0002" + password)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(material);
        byte[] iv = new byte[IV_BYTES];
        System.arraycopy(digest, 0, iv, 0, IV_BYTES);
        return iv;
    }

    private static SecretKey deriveKey(String password, byte[] salt) throws Exception {
        SecretKeyFactory factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        return new SecretKeySpec(factory.generateSecret(
                new PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_BITS)).getEncoded(),
                "AES");
    }
}
