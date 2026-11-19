package com.bb_docs.hermitix.orbit.plugin;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 插件包签名工具（**发布侧**用）。
 *
 * ```bash
 * # 生成密钥对：第一行是公钥（配到 PLUGIN_SIGNATURE_PUBLIC_KEY），第二行是私钥（留在发布侧）
 * java -cp target/hermitix-orbit.jar com.bb_docs.hermitix.orbit.plugin.PluginPackageSigner --gen-key
 *
 * # 对插件包签名 → 生成 plugins/<id>.zip.sig
 * java -cp target/hermitix-orbit.jar com.bb_docs.hermitix.orbit.plugin.PluginPackageSigner \
 *      --sign plugins/audit.zip --key <私钥 Base64>
 * ```
 *
 * <p>与运行期校验共用同一套算法（Ed25519、X.509/PKCS#8、Base64），免得两边各写一套、对不上。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public final class PluginPackageSigner {

    private PluginPackageSigner() {
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> options = parseOptions(args);
        if (options.containsKey("gen-key")) {
            generateKeyPair();
            return;
        }
        String zipPath = options.get("sign");
        String privateKey = options.get("key");
        if (zipPath == null || zipPath.isEmpty() || privateKey == null) {
            usage();
            System.exit(1);
            return;
        }
        File packageFile = new File(zipPath);
        if (!packageFile.isFile()) {
            System.err.println("找不到插件包：" + zipPath);
            System.exit(1);
            return;
        }
        String signature = sign(Files.readAllBytes(packageFile.toPath()), privateKey);
        File signatureFile = new File(packageFile.getParentFile(), packageFile.getName() + ".sig");
        Files.writeString(signatureFile.toPath(), signature, StandardCharsets.UTF_8);
        System.out.println("已签名：" + signatureFile.getPath());
    }

    /** 生成密钥对并打印（公钥在前、私钥在后，各一行）。 */
    public static void generateKeyPair() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("Ed25519");
        KeyPair pair = generator.generateKeyPair();
        System.out.println(Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()));
        System.out.println(Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded()));
    }

    /** 对内容签名，返回 Base64。 */
    public static String sign(byte[] content, String privateKeyBase64) throws Exception {
        PrivateKey key = KeyFactory.getInstance("Ed25519")
                .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(privateKeyBase64.trim())));
        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(key);
        signer.update(content);
        return Base64.getEncoder().encodeToString(signer.sign());
    }

    private static Map<String, String> parseOptions(String[] args) {
        Map<String, String> options = new LinkedHashMap<>();
        List<String> list = List.of(args);
        for (int i = 0; i < list.size(); i++) {
            String arg = list.get(i);
            if (!arg.startsWith("--")) {
                continue;
            }
            String name = arg.substring(2);
            boolean hasValue = (i + 1) < list.size() && !list.get(i + 1).startsWith("--");
            options.put(name, hasValue ? list.get(i + 1) : "");
            if (hasValue) {
                i++;
            }
        }
        return options;
    }

    private static void usage() {
        System.err.println("用法：--gen-key  |  --sign <插件包.zip> --key <私钥 Base64>");
    }
}
