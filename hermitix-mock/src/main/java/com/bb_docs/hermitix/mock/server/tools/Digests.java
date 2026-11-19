package com.bb_docs.hermitix.mock.server.tools;

import com.bb_docs.hermitix.mock.server.tools.Codecs;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.zip.CRC32;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 摘要与校验码工具（脚本 {@code request.tools.digest}）：MD5 / SHA-1 / SHA-256 /
 * HMAC-SHA256 / CRC32。
 *
 * <p>用 JDK 的 {@code MessageDigest}/{@code Mac}——标准实现，无需第三方库。
 * 全部方法**不吞异常**：算法名固定为 JDK 必带，缺失属环境损坏，直接抛。
 */
public final class Digests {

    private final Codecs codecs = new Codecs();

    public Digests() {
    }

    /** MD5 十六进制小写（32 位）。 */
    public String md5(String text) {
        return hex("MD5", bytes(text));
    }

    /** SHA-1 十六进制小写（40 位）。 */
    public String sha1(String text) {
        return hex("SHA-1", bytes(text));
    }

    /** SHA-256 十六进制小写（64 位）。 */
    public String sha256(String text) {
        return hex("SHA-256", bytes(text));
    }

    /** HMAC-SHA256 十六进制小写（密钥与消息均按 UTF-8）。 */
    public String hmacSha256(String key, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(bytes(key), "HmacSHA256"));
            return codecs.hex(mac.doFinal(bytes(text)));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 计算失败: " + e.getMessage(), e);
        }
    }

    /** CRC32（十进制无符号串）——银行定长报文的校验码字段常用。 */
    public String crc32(String text) {
        CRC32 crc = new CRC32();
        crc.update(bytes(text));
        return Long.toUnsignedString(crc.getValue());
    }

    private String hex(String algorithm, byte[] data) {
        try {
            return codecs.hex(MessageDigest.getInstance(algorithm).digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 缺少摘要算法 " + algorithm, e);
        }
    }

    private static byte[] bytes(String s) {
        return (s == null ? "" : s).getBytes(StandardCharsets.UTF_8);
    }
}
