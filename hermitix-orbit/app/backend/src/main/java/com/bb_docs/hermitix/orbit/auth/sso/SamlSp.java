package com.bb_docs.hermitix.orbit.auth.sso;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.Deflater;
import javax.xml.XMLConstants;
import javax.xml.crypto.dsig.XMLSignature;
import javax.xml.crypto.dsig.XMLSignatureFactory;
import javax.xml.crypto.dsig.dom.DOMValidateContext;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * SAML 2.0 **SP（服务提供方）**：发 AuthnRequest、解 SAMLResponse 并**验签**。
 *
 * <p>不引库：AuthnRequest 用 deflate+base64 的 **HTTP-Redirect** 绑定；Response 用 **HTTP-POST** 绑定，
 * 数字签名用 JDK 自带的 `javax.xml.crypto.dsig`（XMLDSig）按配置的 IdP 证书校验。</p>
 *
 * <p>安全：解析前关闭 DTD / 外部实体（防 XXE）；**验签不过一律拒绝**；顺带校验 Conditions 的
 * `NotOnOrAfter` 与 Audience（尽力而为，字段缺失则跳过）。</p>
 */
final class SamlSp {

    private static final String SAML_NS = "urn:oasis:names:tc:SAML:2.0:assertion";
    private static final String PROTOCOL_NS = "urn:oasis:names:tc:SAML:2.0:protocol";
    private static final SecureRandom RANDOM = new SecureRandom();

    private SamlSp() {
    }

    /** 生成 AuthnRequest 的**重定向 URL**（含 deflate+base64 的 SAMLRequest 与 RelayState=state）。 */
    static String authorizeUrl(String idpSsoUrl, String spEntityId, String acsUrl, String state) {
        String requestId = "_" + Long.toHexString(RANDOM.nextLong());
        String xml = "<samlp:AuthnRequest xmlns:samlp=\"" + PROTOCOL_NS + "\" xmlns:saml=\"" + SAML_NS + "\""
                + " ID=\"" + requestId + "\" Version=\"2.0\" IssueInstant=\"" + instant() + "\""
                + " Destination=\"" + esc(idpSsoUrl) + "\" AssertionConsumerServiceURL=\"" + esc(acsUrl) + "\""
                + " ProtocolBinding=\"urn:oasis:names:tc:SAML:2.0:bindings:HTTP-POST\">"
                + "<saml:Issuer>" + esc(spEntityId) + "</saml:Issuer>"
                + "<samlp:NameIDPolicy Format=\"urn:oasis:names:tc:SAML:1.1:nameid-format:unspecified\" AllowCreate=\"true\"/>"
                + "</samlp:AuthnRequest>";
        String encoded = URLEncoder.encode(deflateBase64(xml), StandardCharsets.UTF_8);
        String separator = idpSsoUrl.contains("?") ? "&" : "?";
        String relay = state == null ? "" : "&RelayState=" + URLEncoder.encode(state, StandardCharsets.UTF_8);
        return idpSsoUrl + separator + "SAMLRequest=" + encoded + relay;
    }

    /**
     * 校验并解析 SAMLResponse（base64），返回 `{externalId, username, email}`；**验签不过返回 null**。
     *
     * @param idpCertPem IdP 签名证书（PEM 或裸 base64/DER）
     */
    static Map<String, Object> parseResponse(String samlResponseBase64, String idpCertPem, String spEntityId) {
        if (samlResponseBase64 == null || idpCertPem == null || idpCertPem.isBlank()) {
            return null;
        }
        try {
            byte[] xml = Base64.getMimeDecoder().decode(samlResponseBase64);
            Document document = parseSecure(xml);
            if (!verifySignature(document, idpCertPem)) {
                return null;
            }
            return extract(document, spEntityId);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Map<String, Object> extract(Document document, String spEntityId) {
        NodeList assertions = document.getElementsByTagNameNS(SAML_NS, "Assertion");
        if (assertions.getLength() == 0) {
            return null;
        }
        Element assertion = (Element) assertions.item(0);
        if (!audienceOk(assertion, spEntityId) || !conditionsOk(assertion)) {
            return null;
        }
        // Subject/NameID
        NodeList nameIds = assertion.getElementsByTagNameNS(SAML_NS, "NameID");
        String nameId = nameIds.getLength() > 0 ? nameIds.item(0).getTextContent().trim() : null;
        // AttributeStatement → 属性
        Map<String, String> attributes = new LinkedHashMap<>();
        NodeList attrNodes = assertion.getElementsByTagNameNS(SAML_NS, "Attribute");
        for (int i = 0; i < attrNodes.getLength(); i++) {
            Element attribute = (Element) attrNodes.item(i);
            String name = attribute.getAttribute("Name");
            NodeList values = attribute.getElementsByTagNameNS(SAML_NS, "AttributeValue");
            if (!name.isEmpty() && values.getLength() > 0) {
                attributes.putIfAbsent(name, values.item(0).getTextContent().trim());
            }
        }
        String email = first(attributes, "email", "mail", "EmailAddress",
                "http://schemas.xmlsoap.org/ws/2005/05/identity/claims/emailaddress");
        String username = first(attributes, "username", "uid", "UserName", "name",
                "http://schemas.xmlsoap.org/ws/2005/05/identity/claims/name");
        if (username == null) {
            username = nameId != null ? nameId : email;
        }
        String externalId = nameId != null ? nameId : (email != null ? email : username);
        if (externalId == null) {
            return null;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("externalId", externalId);
        result.put("username", username);
        result.put("email", email);
        return result;
    }

    private static boolean verifySignature(Document document, String idpCertPem) throws Exception {
        NodeList signatures = document.getElementsByTagNameNS(XMLSignature.XMLNS, "Signature");
        if (signatures.getLength() == 0) {
            return false;
        }
        X509Certificate certificate = certificate(idpCertPem);
        XMLSignatureFactory factory = XMLSignatureFactory.getInstance("DOM");
        DOMValidateContext context = new DOMValidateContext(certificate.getPublicKey(), signatures.item(0));
        // 允许引用找到同文档中的元素
        context.setProperty("org.jcp.xml.dsig.secureValidation", Boolean.TRUE);
        XMLSignature signature = factory.unmarshalXMLSignature(context);
        return signature.validate(context);
    }

    private static X509Certificate certificate(String pem) throws Exception {
        String base64 = pem.replace("-----BEGIN CERTIFICATE-----", "")
                .replace("-----END CERTIFICATE-----", "")
                .replaceAll("\\s", "");
        byte[] der = Base64.getDecoder().decode(base64);
        return (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(der));
    }

    private static Document parseSecure(byte[] xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        DocumentBuilder builder = factory.newDocumentBuilder();
        return builder.parse(new ByteArrayInputStream(xml));
    }

    private static boolean audienceOk(Element assertion, String spEntityId) {
        if (spEntityId == null || spEntityId.isEmpty()) {
            return true;
        }
        NodeList audiences = assertion.getElementsByTagNameNS(SAML_NS, "Audience");
        if (audiences.getLength() == 0) {
            return true;
        }
        for (int i = 0; i < audiences.getLength(); i++) {
            if (spEntityId.equals(audiences.item(i).getTextContent().trim())) {
                return true;
            }
        }
        return false;
    }

    private static boolean conditionsOk(Element assertion) {
        NodeList conditions = assertion.getElementsByTagNameNS(SAML_NS, "Conditions");
        if (conditions.getLength() == 0) {
            return true;
        }
        String notOnOrAfter = ((Element) conditions.item(0)).getAttribute("NotOnOrAfter");
        if (notOnOrAfter == null || notOnOrAfter.isEmpty()) {
            return true;
        }
        try {
            java.time.Instant expiry = java.time.Instant.parse(notOnOrAfter);
            return expiry.isAfter(java.time.Instant.now().minusSeconds(60));   // 容忍时钟偏差
        } catch (Exception ignored) {
            return true;
        }
    }

    private static String first(Map<String, String> attributes, String... names) {
        for (String name : names) {
            if (attributes.get(name) != null && !attributes.get(name).isEmpty()) {
                return attributes.get(name);
            }
        }
        return null;
    }

    private static String deflateBase64(String text) {
        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);   // nowrap
        deflater.setInput(text.getBytes(StandardCharsets.UTF_8));
        deflater.finish();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        while (!deflater.finished()) {
            int count = deflater.deflate(buffer);
            out.write(buffer, 0, count);
        }
        deflater.end();
        return Base64.getEncoder().encodeToString(out.toByteArray());
    }

    private static String instant() {
        return java.time.Instant.now().toString();
    }

    private static String esc(String value) {
        return value == null ? "" : value.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;");
    }
}
