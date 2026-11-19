package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.common.ApiException;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * 插件包签名校验（Ed25519 **分离式**签名）。
 *
 * <p>只持有公钥即可验签，私钥由发布侧保管。开启后两处都要校验：</p>
 * <ol>
 *   <li>**安装时**：先验签再落盘——坏包不该进插件目录；</li>
 *   <li>**装载时**：目录里的 `*.zip` 要用同名 `.sig` 验签——否则绕过安装接口、直接丢个包进目录就进去了。</li>
 * </ol>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class PluginSignatureVerifier {

    private final PublicKey publicKey;

    public PluginSignatureVerifier(String publicKeyBase64) {
        if (publicKeyBase64 == null || publicKeyBase64.isEmpty()) {
            throw new IllegalArgumentException(
                    "开启了插件包签名校验，但没有配置公钥（PLUGIN_SIGNATURE_PUBLIC_KEY）");
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(publicKeyBase64.trim());
            this.publicKey = KeyFactory.getInstance("Ed25519")
                    .generatePublic(new X509EncodedKeySpec(decoded));
        } catch (Exception ex) {
            throw new IllegalArgumentException("插件包公钥不合法：" + ex.getMessage());
        }
    }

    /** 校验签名；不通过直接抛（由接口层转成明确提示）。 */
    public void verify(byte[] content, String signatureBase64) {
        if (signatureBase64 == null || signatureBase64.isEmpty()) {
            throw ApiException.business("该部署已开启插件包签名校验，安装时必须提供 signature");
        }
        try {
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(publicKey);
            verifier.update(content);
            if (!verifier.verify(Base64.getDecoder().decode(signatureBase64.trim()))) {
                throw ApiException.business("插件包签名校验未通过");
            }
        } catch (ApiException ex) {
            throw ex;
        } catch (Exception ex) {
            throw ApiException.business("插件包签名校验失败：" + ex.getMessage());
        }
    }

    /**
     * 校验磁盘上的插件包（用同名 `.sig` 文件）。
     *
     * @throws IllegalStateException 缺签名文件或验签不通过（装载方据此跳过该包）
     */
    public void verifyPackage(File zipFile) {
        File signatureFile = new File(zipFile.getParentFile(), zipFile.getName() + ".sig");
        if (!signatureFile.isFile()) {
            throw new IllegalStateException("插件包缺少签名文件：" + signatureFile.getName());
        }
        try {
            verify(Files.readAllBytes(zipFile.toPath()),
                    Files.readString(signatureFile.toPath(), StandardCharsets.UTF_8));
        } catch (ApiException ex) {
            throw new IllegalStateException(ex.getMessage(), ex);
        } catch (IOException ex) {
            throw new IllegalStateException("读取插件包失败：" + ex.getMessage(), ex);
        }
    }
}
