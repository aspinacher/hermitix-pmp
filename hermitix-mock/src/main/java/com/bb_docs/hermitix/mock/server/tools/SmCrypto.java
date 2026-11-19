package com.bb_docs.hermitix.mock.server.tools;

import org.bouncycastle.asn1.gm.GMNamedCurves;
import org.bouncycastle.asn1.x9.X9ECParameters;
import org.bouncycastle.crypto.AsymmetricCipherKeyPair;
import org.bouncycastle.crypto.CipherParameters;
import org.bouncycastle.crypto.digests.SM3Digest;
import org.bouncycastle.crypto.engines.SM2Engine;
import org.bouncycastle.crypto.engines.SM4Engine;
import org.bouncycastle.crypto.generators.ECKeyPairGenerator;
import org.bouncycastle.crypto.modes.CBCBlockCipher;
import org.bouncycastle.crypto.paddings.PKCS7Padding;
import org.bouncycastle.crypto.paddings.PaddedBufferedBlockCipher;
import org.bouncycastle.crypto.params.ECDomainParameters;
import org.bouncycastle.crypto.params.ECKeyGenerationParameters;
import org.bouncycastle.crypto.params.ECPrivateKeyParameters;
import org.bouncycastle.crypto.params.ECPublicKeyParameters;
import org.bouncycastle.crypto.params.KeyParameter;
import org.bouncycastle.crypto.params.ParametersWithID;
import org.bouncycastle.crypto.params.ParametersWithIV;
import org.bouncycastle.crypto.params.ParametersWithRandom;
import org.bouncycastle.crypto.signers.SM2Signer;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 国密算法工具（脚本 {@code request.tools.sm}）：SM3 / SM4 / SM2。
 *
 * <p><b>用 BouncyCastle 而非自实现</b>：SM 算法的正确实现涉及大量密码学细节
 * （曲线参数、填充、签名随机数），自写等于制造安全缺陷。本类直接调 BC 的
 * **轻量级 API**（{@code org.bouncycastle.crypto.*}），不注册 JCE Provider——
 * 避免与宿主框架（Micronaut / Quarkus 等）的 Provider 管理互相干扰。
 *
 * <p><b>口径（写清楚，别猜）</b>：
 * <ul>
 *   <li>SM4：**CBC + PKCS7 填充**；密钥 16 字节、IV 16 字节（hex 传入）；IV 缺省全零</li>
 *   <li>SM2：曲线 {@code sm2p256v1}；签名/加密用国密默认用户标识
 *       {@code 1234567812345678}；**密文顺序 C1C3C2**（国密标准，非 BC 默认的 C1C2C3）</li>
 *   <li>密钥/密文在脚本侧一律用 **hex 或 Base64 字符串**（二进制不进脚本）</li>
 * </ul>
 */
public final class SmCrypto {

    /** 国密签名/加密默认用户标识（GM/T 0003）。 */
    public static final String DEFAULT_USER_ID = "1234567812345678";

    private static final X9ECParameters SM2_CURVE = GMNamedCurves.getByName("sm2p256v1");
    private static final ECDomainParameters SM2_DOMAIN = new ECDomainParameters(
        SM2_CURVE.getCurve(), SM2_CURVE.getG(), SM2_CURVE.getN(), SM2_CURVE.getH());

    private final Codecs codecs = new Codecs();
    private final SecureRandom random = new SecureRandom();

    public SmCrypto() {
    }

    // ===== SM3 =====

    /** SM3 摘要（hex 小写，64 字符）。 */
    public String sm3Hex(String text) {
        return codecs.hex(sm3Bytes(text));
    }

    /** SM3 摘要（Base64）。 */
    public String sm3Base64(String text) {
        return codecs.base64Bytes(sm3Bytes(text));
    }

    private byte[] sm3Bytes(String text) {
        byte[] in = (text == null ? "" : text).getBytes(StandardCharsets.UTF_8);
        SM3Digest digest = new SM3Digest();
        digest.update(in, 0, in.length);
        byte[] out = new byte[digest.getDigestSize()];
        digest.doFinal(out, 0);
        return out;
    }

    // ===== SM4 =====

    /** SM4 加密（CBC+PKCS7）→ hex。ivHex 为空 ⇒ 全零 IV。 */
    public String sm4EncryptHex(String keyHex, String ivHex, String plain) {
        return codecs.hex(sm4(keyHex, ivHex, (plain == null ? "" : plain).getBytes(StandardCharsets.UTF_8), true));
    }

    /** SM4 解密（CBC+PKCS7）：hex 密文 → 明文文本。 */
    public String sm4DecryptHex(String keyHex, String ivHex, String cipherHex) {
        return new String(sm4(keyHex, ivHex, codecs.unhex(cipherHex), false), StandardCharsets.UTF_8);
    }

    /** SM4 加密 → Base64。 */
    public String sm4EncryptBase64(String keyHex, String ivHex, String plain) {
        return codecs.base64Bytes(
            sm4(keyHex, ivHex, (plain == null ? "" : plain).getBytes(StandardCharsets.UTF_8), true));
    }

    /** SM4 解密（Base64 密文）。 */
    public String sm4DecryptBase64(String keyHex, String ivHex, String cipherBase64) {
        return new String(sm4(keyHex, ivHex, codecs.base64DecodeBytes(cipherBase64), false),
            StandardCharsets.UTF_8);
    }

    private byte[] sm4(String keyHex, String ivHex, byte[] data, boolean encrypt) {
        byte[] key = codecs.unhex(keyHex);
        if (key.length != 16) {
            throw new IllegalArgumentException("SM4 密钥必须为 16 字节（hex 32 字符），实际 " + key.length + " 字节");
        }
        byte[] iv = (ivHex == null || ivHex.isBlank()) ? new byte[16] : codecs.unhex(ivHex);
        if (iv.length != 16) {
            throw new IllegalArgumentException("SM4 IV 必须为 16 字节（hex 32 字符），实际 " + iv.length + " 字节");
        }
        PaddedBufferedBlockCipher cipher = new PaddedBufferedBlockCipher(
            new CBCBlockCipher(new SM4Engine()), new PKCS7Padding());
        cipher.init(encrypt, new ParametersWithIV(new KeyParameter(key), iv));
        byte[] out = new byte[cipher.getOutputSize(data.length)];
        int len = cipher.processBytes(data, 0, data.length, out, 0);
        try {
            len += cipher.doFinal(out, len);
        } catch (Exception e) {
            throw new IllegalStateException("SM4 " + (encrypt ? "加密" : "解密")
                + "失败（密钥/IV 不符或密文被篡改）: " + e.getMessage(), e);
        }
        byte[] result = new byte[len];
        System.arraycopy(out, 0, result, 0, len);
        return result;
    }

    // ===== SM2 =====

    /**
     * 生成 SM2 密钥对。
     *
     * @return {@code {"privateKey": hex(32 字节), "publicKey": hex(未压缩点, 65 字节)}}，
     *         与 {@link #sm2Sign}/{@link #sm2Verify}/{@link #sm2Encrypt}/{@link #sm2Decrypt}
     *         的入参口径一致（均为 hex）
     */
    public Map<String, String> sm2GenerateKeyPair() {
        ECKeyPairGenerator gen = new ECKeyPairGenerator();
        gen.init(new ECKeyGenerationParameters(SM2_DOMAIN, random));
        AsymmetricCipherKeyPair pair = gen.generateKeyPair();
        ECPrivateKeyParameters priv = (ECPrivateKeyParameters) pair.getPrivate();
        ECPublicKeyParameters pub = (ECPublicKeyParameters) pair.getPublic();
        Map<String, String> out = new LinkedHashMap<>();
        out.put("privateKey", codecs.hex(priv.getD().toByteArray()).length() > 64
            ? codecs.hex(priv.getD().toByteArray()).substring(codecs.hex(priv.getD().toByteArray()).length() - 64)
            : leftPadHex(codecs.hex(priv.getD().toByteArray())));
        out.put("publicKey", codecs.hex(pub.getQ().getEncoded(false)));
        return out;
    }

    /** SM2 签名（含默认用户标识）→ Base64。 */
    public String sm2Sign(String privateKeyHex, String data) {
        try {
            SM2Signer signer = new SM2Signer();
            CipherParameters params = new ParametersWithID(
                new ParametersWithRandom(privateKey(privateKeyHex), random), userId());
            signer.init(true, params);
            byte[] in = (data == null ? "" : data).getBytes(StandardCharsets.UTF_8);
            signer.update(in, 0, in.length);
            return codecs.base64Bytes(signer.generateSignature());
        } catch (Exception e) {
            throw new IllegalStateException("SM2 签名失败: " + e.getMessage(), e);
        }
    }

    /** SM2 验签（含默认用户标识）。 */
    public boolean sm2Verify(String publicKeyHex, String data, String signatureBase64) {
        try {
            SM2Signer signer = new SM2Signer();
            signer.init(false, new ParametersWithID(publicKey(publicKeyHex), userId()));
            byte[] in = (data == null ? "" : data).getBytes(StandardCharsets.UTF_8);
            signer.update(in, 0, in.length);
            return signer.verifySignature(codecs.base64DecodeBytes(signatureBase64));
        } catch (Exception e) {
            return false;   // 验签失败（含密钥/签名格式错）统一按"不通过"处理
        }
    }

    /** SM2 加密（C1C3C2）→ Base64。 */
    public String sm2Encrypt(String publicKeyHex, String plain) {
        SM2Engine engine = new SM2Engine(SM2Engine.Mode.C1C3C2);
        engine.init(true, new ParametersWithRandom(publicKey(publicKeyHex), random));
        byte[] in = (plain == null ? "" : plain).getBytes(StandardCharsets.UTF_8);
        try {
            return codecs.base64Bytes(engine.processBlock(in, 0, in.length));
        } catch (Exception e) {
            throw new IllegalStateException("SM2 加密失败: " + e.getMessage(), e);
        }
    }

    /** SM2 解密（C1C3C2）。 */
    public String sm2Decrypt(String privateKeyHex, String cipherBase64) {
        SM2Engine engine = new SM2Engine(SM2Engine.Mode.C1C3C2);
        engine.init(false, privateKey(privateKeyHex));
        byte[] in = codecs.base64DecodeBytes(cipherBase64);
        try {
            return new String(engine.processBlock(in, 0, in.length), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalStateException("SM2 解密失败: " + e.getMessage(), e);
        }
    }

    private static ECPrivateKeyParameters privateKey(String hex) {
        byte[] bytes = new Codecs().unhex(hex);
        return new ECPrivateKeyParameters(new BigInteger(1, bytes), SM2_DOMAIN);
    }

    private static ECPublicKeyParameters publicKey(String hex) {
        byte[] bytes = new Codecs().unhex(hex);
        try {
            return new ECPublicKeyParameters(SM2_CURVE.getCurve().decodePoint(bytes), SM2_DOMAIN);
        } catch (Exception e) {
            throw new IllegalArgumentException("SM2 公钥格式非法（应为未压缩点 hex，65 字节）", e);
        }
    }

    private static byte[] userId() {
        return DEFAULT_USER_ID.getBytes(StandardCharsets.UTF_8);
    }

    private static String leftPadHex(String hex) {
        StringBuilder sb = new StringBuilder(hex);
        while (sb.length() < 64) {
            sb.insert(0, '0');
        }
        return sb.toString();
    }
}
