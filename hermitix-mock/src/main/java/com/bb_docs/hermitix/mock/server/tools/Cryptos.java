package com.bb_docs.hermitix.mock.server.tools;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 通用加解密工具（脚本 {@code request.tools.crypto}）：AES 与 RSA。
 *
 * <p>用 JDK 内置 JCE（标准实现，零依赖）。国密算法见 {@link SmCrypto}。
 * 密钥/密文同样一律用字符串（hex / Base64）承载，二进制不进脚本。
 *
 * <p>口径：AES 为 **CBC + PKCS5Padding**（JCE 命名；PKCS5 与 PKCS7 对 AES 等价），
 * 另有 ECB 便捷方法；RSA 签名缺省 **SHA256withRSA**，加密缺省 **RSA/ECB/PKCS1Padding**。
 */
public final class Cryptos {

    private final Codecs codecs = new Codecs();

    public Cryptos() {
    }

    // ===== AES =====

    /** AES-CBC 加密 → Base64。keyHex 长度须为 16/24/32 字节（对应 AES-128/192/256）。 */
    public String aesEncryptBase64(String keyHex, String ivHex, String plain) {
        return Base64.getEncoder().encodeToString(
            aes(Cipher.ENCRYPT_MODE, keyHex, ivHex, (plain == null ? "" : plain).getBytes(StandardCharsets.UTF_8)));
    }

    /** AES-CBC 解密（Base64 密文）。 */
    public String aesDecryptBase64(String keyHex, String ivHex, String cipherBase64) {
        return new String(aes(Cipher.DECRYPT_MODE, keyHex, ivHex, Base64.getDecoder().decode(cipherBase64.trim())),
            StandardCharsets.UTF_8);
    }

    /** AES-ECB 加密 → Base64（无 IV）。 */
    public String aesEcbEncryptBase64(String keyHex, String plain) {
        return Base64.getEncoder().encodeToString(
            doAes("AES/ECB/PKCS5Padding", Cipher.ENCRYPT_MODE, keyHex, null,
                (plain == null ? "" : plain).getBytes(StandardCharsets.UTF_8)));
    }

    /** AES-ECB 解密（Base64 密文）。 */
    public String aesEcbDecryptBase64(String keyHex, String cipherBase64) {
        return new String(doAes("AES/ECB/PKCS5Padding", Cipher.DECRYPT_MODE, keyHex, null,
            Base64.getDecoder().decode(cipherBase64.trim())), StandardCharsets.UTF_8);
    }

    private byte[] aes(int mode, String keyHex, String ivHex, byte[] data) {
        byte[] iv = (ivHex == null || ivHex.isBlank()) ? new byte[16] : codecs.unhex(ivHex);
        return doAes("AES/CBC/PKCS5Padding", mode, keyHex, iv, data);
    }

    private byte[] doAes(String transformation, int mode, String keyHex, byte[] iv, byte[] data) {
        byte[] key = codecs.unhex(keyHex);
        if (key.length != 16 && key.length != 24 && key.length != 32) {
            throw new IllegalArgumentException(
                "AES 密钥必须为 16/24/32 字节（hex 32/48/64 字符），实际 " + key.length + " 字节");
        }
        try {
            Cipher cipher = Cipher.getInstance(transformation);
            SecretKeySpec keySpec = new SecretKeySpec(key, "AES");
            if (iv != null) {
                cipher.init(mode, keySpec, new IvParameterSpec(iv));
            } else {
                cipher.init(mode, keySpec);
            }
            return cipher.doFinal(data);
        } catch (Exception e) {
            throw new IllegalStateException("AES 运算失败: " + e.getMessage(), e);
        }
    }

    // ===== RSA =====

    /** 生成 RSA 密钥对（缺省 2048 位）。
     *
     *  @return {@code {"privateKey": PKCS#8 Base64, "publicKey": X.509 Base64}}
     */
    public Map<String, String> rsaGenerateKeyPair() {
        return rsaGenerateKeyPair(2048);
    }

    public Map<String, String> rsaGenerateKeyPair(int bits) {
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(bits);
            KeyPair pair = gen.generateKeyPair();
            Map<String, String> out = new LinkedHashMap<>();
            out.put("privateKey", Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()));
            out.put("publicKey", Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()));
            return out;
        } catch (Exception e) {
            throw new IllegalStateException("RSA 密钥对生成失败: " + e.getMessage(), e);
        }
    }

    /** RSA 签名（PKCS#8 私钥 Base64）→ 签名 Base64。缺省 SHA256withRSA。 */
    public String rsaSign(String privateKeyBase64, String data) {
        return rsaSign(privateKeyBase64, data, "SHA256withRSA");
    }

    public String rsaSign(String privateKeyBase64, String data, String algorithm) {
        try {
            Signature signer = Signature.getInstance(algorithm);
            signer.initSign(privateKey(privateKeyBase64));
            signer.update((data == null ? "" : data).getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signer.sign());
        } catch (Exception e) {
            throw new IllegalStateException("RSA 签名失败: " + e.getMessage(), e);
        }
    }

    /** RSA 验签（X.509 公钥 Base64）；任何失败（含格式错）返回 false。 */
    public boolean rsaVerify(String publicKeyBase64, String data, String signatureBase64) {
        return rsaVerify(publicKeyBase64, data, signatureBase64, "SHA256withRSA");
    }

    public boolean rsaVerify(String publicKeyBase64, String data, String signatureBase64, String algorithm) {
        try {
            Signature verifier = Signature.getInstance(algorithm);
            verifier.initVerify(publicKey(publicKeyBase64));
            verifier.update((data == null ? "" : data).getBytes(StandardCharsets.UTF_8));
            return verifier.verify(Base64.getDecoder().decode(signatureBase64.trim()));
        } catch (Exception e) {
            return false;
        }
    }

    /** RSA 加密（PKCS#1 v1.5）→ Base64。 */
    public String rsaEncrypt(String publicKeyBase64, String plain) {
        try {
            Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            cipher.init(Cipher.ENCRYPT_MODE, publicKey(publicKeyBase64));
            return Base64.getEncoder().encodeToString(
                cipher.doFinal((plain == null ? "" : plain).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("RSA 加密失败: " + e.getMessage(), e);
        }
    }

    /** RSA 解密（PKCS#1 v1.5）。 */
    public String rsaDecrypt(String privateKeyBase64, String cipherBase64) {
        try {
            Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
            cipher.init(Cipher.DECRYPT_MODE, privateKey(privateKeyBase64));
            return new String(cipher.doFinal(Base64.getDecoder().decode(cipherBase64.trim())),
                StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("RSA 解密失败: " + e.getMessage(), e);
        }
    }

    private static PrivateKey privateKey(String base64) throws Exception {
        byte[] der = Base64.getDecoder().decode(base64.trim());
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
    }

    private static PublicKey publicKey(String base64) throws Exception {
        byte[] der = Base64.getDecoder().decode(base64.trim());
        return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(der));
    }
}
