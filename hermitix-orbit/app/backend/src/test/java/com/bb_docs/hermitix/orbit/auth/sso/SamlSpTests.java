package com.bb_docs.hermitix.orbit.auth.sso;

import com.bb_docs.hermitix.orbit.TestTemp;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * SAML SP 的 SAMLResponse 解析与**验签**：用真签名的断言走通提取逻辑（无签名 / 篡改 / Audience
 * 不匹配 / 过期 / 非法 base64 一律拒绝）。签名与密钥生成见 {@link SamlTestSupport}。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
class SamlSpTests {

    private static final String SP = "sp-entity";

    @Test
    void signedAssertionRoundTripAndRejections() throws Exception {
        SamlTestSupport.Keys keys = SamlTestSupport.generateKeys(TestTemp.dir("saml"));
        Instant future = Instant.now().plusSeconds(600);

        // 有效断言：NameID + Audience 匹配 + 未过期 + 属性（email / username）
        Map<String, Object> parsed = SamlSp.parseResponse(
                SamlTestSupport.signedResponse(SP, future, "user-123", "u@x.com", "bob", keys.key()),
                keys.certPem(), SP);
        assertNotNull(parsed, "有效签名的断言应解析成功");
        assertEquals("user-123", parsed.get("externalId"));
        assertEquals("bob", parsed.get("username"));
        assertEquals("u@x.com", parsed.get("email"));

        // 无签名 → 拒绝
        assertNull(SamlSp.parseResponse(
                SamlTestSupport.unsignedResponse(SP, future, "user-123", "u@x.com", "bob"), keys.certPem(), SP));
        // 篡改已签名内容 → 验签不过
        String signed = SamlTestSupport.signedResponse(SP, future, "user-123", "u@x.com", "bob", keys.key());
        String tampered = new String(Base64.getDecoder().decode(signed), StandardCharsets.UTF_8)
                .replace("user-123", "hacker");
        assertNull(SamlSp.parseResponse(
                Base64.getEncoder().encodeToString(tampered.getBytes(StandardCharsets.UTF_8)), keys.certPem(), SP));
        // Audience 不匹配 / 已过期 → 拒绝
        assertNull(SamlSp.parseResponse(
                SamlTestSupport.signedResponse("other-sp", future, "user-123", "u@x.com", "bob", keys.key()),
                keys.certPem(), SP));
        assertNull(SamlSp.parseResponse(
                SamlTestSupport.signedResponse(SP, Instant.now().minusSeconds(600), "user-123", "u@x.com", "bob",
                        keys.key()), keys.certPem(), SP));
        // 非法 base64 → 拒绝
        assertNull(SamlSp.parseResponse("!!!not-base64!!!", keys.certPem(), SP));
    }
}
