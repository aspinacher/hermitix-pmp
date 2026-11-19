package com.bb_docs.hermitix.orbit.auth.sso;

import org.w3c.dom.Document;

import javax.xml.crypto.dsig.CanonicalizationMethod;
import javax.xml.crypto.dsig.DigestMethod;
import javax.xml.crypto.dsig.Reference;
import javax.xml.crypto.dsig.SignatureMethod;
import javax.xml.crypto.dsig.SignedInfo;
import javax.xml.crypto.dsig.Transform;
import javax.xml.crypto.dsig.XMLSignatureFactory;
import javax.xml.crypto.dsig.dom.DOMSignContext;
import javax.xml.crypto.dsig.spec.C14NMethodParameterSpec;
import javax.xml.crypto.dsig.spec.TransformParameterSpec;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * 测试辅助：造一对 RSA 密钥 + 自签证书（keytool），并用 JDK XMLDSig 对 SAML 断言**真签名**。
 * 供 {@link SamlSpTests}（单测）与集成用例（走 ACS HTTP-POST）共用。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
public final class SamlTestSupport {

    private SamlTestSupport() {
    }

    /** 生成的密钥与证书 PEM。 */
    public record Keys(PrivateKey key, String certPem) {
    }

    /** 在 {@code dir} 下用 keytool 造密钥 + 自签证书，返回私钥与证书 PEM。 */
    public static Keys generateKeys(Path dir) throws Exception {
        Path store = dir.resolve("ks.p12");
        Path certFile = dir.resolve("cert.pem");
        keytool("-genkeypair", "-alias", "a", "-keyalg", "RSA", "-keysize", "2048", "-validity", "365",
                "-keystore", store.toString(), "-storetype", "PKCS12",
                "-storepass", "changeit", "-keypass", "changeit", "-dname", "CN=hermitix-orbit-test");
        keytool("-exportcert", "-alias", "a", "-keystore", store.toString(),
                "-storepass", "changeit", "-rfc", "-file", certFile.toString());
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(store)) {
            keyStore.load(in, "changeit".toCharArray());
        }
        return new Keys((PrivateKey) keyStore.getKey("a", "changeit".toCharArray()), Files.readString(certFile));
    }

    /** 构造并**整文档签名**的 SAMLResponse（base64）。 */
    public static String signedResponse(String audience, Instant notOnOrAfter, String nameId,
                                        String email, String username, PrivateKey key) throws Exception {
        return sign(rawResponse(audience, notOnOrAfter, nameId, email, username), key);
    }

    private static String rawResponse(String audience, Instant notOnOrAfter, String nameId,
                                      String email, String username) {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <samlp:Response xmlns:samlp="urn:oasis:names:tc:SAML:2.0:protocol" xmlns:saml="urn:oasis:names:tc:SAML:2.0:assertion">
                  <saml:Assertion>
                    <saml:Subject><saml:NameID>%s</saml:NameID></saml:Subject>
                    <saml:Conditions NotOnOrAfter="%s">
                      <saml:AudienceRestriction><saml:Audience>%s</saml:Audience></saml:AudienceRestriction>
                    </saml:Conditions>
                    <saml:AttributeStatement>
                      <saml:Attribute Name="email"><saml:AttributeValue>%s</saml:AttributeValue></saml:Attribute>
                      <saml:Attribute Name="username"><saml:AttributeValue>%s</saml:AttributeValue></saml:Attribute>
                    </saml:AttributeStatement>
                  </saml:Assertion>
                </samlp:Response>
                """.formatted(nameId, notOnOrAfter, audience, email, username);
    }

    /** 对整文档做 enveloped 签名（Reference URI="" 引用全文），返回 base64。 */
    public static String sign(String xml, PrivateKey key) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        Document document = factory.newDocumentBuilder()
                .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        XMLSignatureFactory signatureFactory = XMLSignatureFactory.getInstance("DOM");
        Reference reference = signatureFactory.newReference("",
                signatureFactory.newDigestMethod(DigestMethod.SHA256, null),
                List.of(signatureFactory.newTransform(Transform.ENVELOPED, (TransformParameterSpec) null)), null, null);
        SignedInfo signedInfo = signatureFactory.newSignedInfo(
                signatureFactory.newCanonicalizationMethod(CanonicalizationMethod.EXCLUSIVE,
                        (C14NMethodParameterSpec) null),
                signatureFactory.newSignatureMethod(SignatureMethod.RSA_SHA256, null), List.of(reference));
        signatureFactory.newXMLSignature(signedInfo, null)
                .sign(new DOMSignContext(key, document.getDocumentElement()));
        Transformer transformer = TransformerFactory.newInstance().newTransformer();
        transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        transformer.transform(new DOMSource(document), new StreamResult(out));
        return Base64.getEncoder().encodeToString(out.toByteArray());
    }

    /** 原始（未签名）响应，供「无签名 → 拒绝」用例。 */
    public static String unsignedResponse(String audience, Instant notOnOrAfter, String nameId,
                                          String email, String username) {
        return Base64.getEncoder().encodeToString(
                rawResponse(audience, notOnOrAfter, nameId, email, username).getBytes(StandardCharsets.UTF_8));
    }

    private static void keytool(String... args) throws Exception {
        boolean win = System.getProperty("os.name").toLowerCase().contains("win");
        List<String> cmd = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", win ? "keytool.exe" : "keytool").toString()));
        cmd.addAll(List.of(args));
        Process process = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        process.waitFor();
        if (process.exitValue() != 0) {
            throw new IllegalStateException("keytool 失败：" + output);
        }
    }
}
