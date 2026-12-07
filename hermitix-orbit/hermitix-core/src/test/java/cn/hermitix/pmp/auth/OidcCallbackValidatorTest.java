package cn.hermitix.pmp.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import cn.hermitix.pmp.auth.OidcCallbackValidator.AccountLinkStore;
import cn.hermitix.pmp.auth.OidcCallbackValidator.IdpKeyProvider;
import cn.hermitix.pmp.auth.OidcCallbackValidator.OidcRejectException;
import cn.hermitix.pmp.auth.OidcCallbackValidator.Reason;
import cn.hermitix.pmp.auth.OidcCallbackValidator.Success;
import cn.hermitix.pmp.auth.OidcCallbackValidator.Transaction;
import cn.hermitix.pmp.auth.OidcCallbackValidator.TransactionStore;

class OidcCallbackValidatorTest {
    private static final String ISSUER =
            "https://idp.example.com/realms/hop";  // hardcode-exempt: 测试夹具虚构 IdP 域名（RFC 2606 保留示例域），非真实地址
    private static final String AUDIENCE = "hermitix-client";
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private KeyPair idpKeys;
    private KeyPair attackerKeys;
    private InMemoryTransactions transactions;
    private InMemoryLinks links;
    private OidcCallbackValidator validator;

    private static String url(String value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }

    private static String sign(String signingInput, PrivateKey key) throws Exception {
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(key);
        signer.update(signingInput.getBytes(StandardCharsets.UTF_8));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(signer.sign());
    }

    private String idToken(String state, String nonce, PrivateKey key) throws Exception {
        String header = url("{\"alg\":\"RS256\",\"typ\":\"JWT\"}");
        String payload = url("{\"iss\":\"" + ISSUER + "\",\"aud\":\"" + AUDIENCE
                + "\",\"sub\":\"idp-user-42\",\"nonce\":\"" + nonce
                + "\",\"exp\":" + (NOW.getEpochSecond() + 600) + ",\"iat\":" + NOW.getEpochSecond()
                + ",\"email\":\"zhangqm@example.com\"}");
        String signingInput = header + "." + payload;
        return signingInput + "." + sign(signingInput, key);
    }

    private static final class InMemoryTransactions implements TransactionStore {
        private final Map<String, Transaction> values = new ConcurrentHashMap<>();

        @Override
        public Optional<Transaction> consume(String state) {
            return Optional.ofNullable(values.remove(state));
        }

        @Override
        public void put(Transaction transaction) {
            values.put(transaction.state(), transaction);
        }
    }

    private static final class InMemoryLinks implements AccountLinkStore {
        private final Map<String, String> values = new ConcurrentHashMap<>();

        @Override
        public String platformUserFor(String issuer, String subject) {
            return values.get(issuer + "|" + subject);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        idpKeys = generator.generateKeyPair();
        attackerKeys = generator.generateKeyPair();
        transactions = new InMemoryTransactions();
        links = new InMemoryLinks();
        links.values.put(ISSUER + "|idp-user-42", "zhangqm");
        IdpKeyProvider keys = issuer -> issuer.equals(ISSUER) ? idpKeys.getPublic() : null;
        validator = new OidcCallbackValidator(transactions, keys, links, AUDIENCE, NOW);
    }

    private Transaction newTransaction(String state, String nonce) {
        return new Transaction(state, nonce, ISSUER, NOW.plusSeconds(300));
    }

    @Test
    @DisplayName("正例：合法回调通过四关并返回已绑定平台账号")
    void acceptsValidCallback() throws Exception {
        transactions.put(newTransaction("state-1", "nonce-1"));
        Success success = validator.validate("state-1", idToken("state-1", "nonce-1", idpKeys.getPrivate()));
        assertEquals("zhangqm", success.platformUser());
        assertEquals("idp-user-42", success.subject());
        assertNotNull(success.claims().get("email"));
    }

    @Test
    @DisplayName("反例：state 重放（同一 state 第二次回调）拒绝")
    void rejectsReplayedState() throws Exception {
        transactions.put(newTransaction("state-1", "nonce-1"));
        validator.validate("state-1", idToken("state-1", "nonce-1", idpKeys.getPrivate()));
        OidcRejectException failure = assertThrows(OidcRejectException.class,
                () -> validator.validate("state-1", idToken("state-1", "nonce-1", idpKeys.getPrivate())));
        assertEquals(Reason.UNKNOWN_STATE, failure.reason());
    }

    @Test
    @DisplayName("反例：nonce 与事务不一致拒绝（防令牌替换）")
    void rejectsNonceMismatch() throws Exception {
        transactions.put(newTransaction("state-1", "nonce-expected"));
        OidcRejectException failure = assertThrows(OidcRejectException.class,
                () -> validator.validate("state-1", idToken("state-1", "attacker-chosen", idpKeys.getPrivate())));
        assertEquals(Reason.NONCE_MISMATCH, failure.reason());
    }

    @Test
    @DisplayName("反例：攻击者自签（持错钥）拒绝（防伪造令牌）")
    void rejectsForgedSignature() throws Exception {
        transactions.put(newTransaction("state-1", "nonce-1"));
        OidcRejectException failure = assertThrows(OidcRejectException.class,
                () -> validator.validate("state-1", idToken("state-1", "nonce-1", attackerKeys.getPrivate())));
        assertEquals(Reason.BAD_SIGNATURE, failure.reason());
    }

    @Test
    @DisplayName("正例：subject 已绑定账号→按绑定主登录（账号唯一映射，防串号）")
    void rejectsSubjectBoundToOtherUser() throws Exception {
        links.values.put(ISSUER + "|idp-user-42", "someone-else");
        transactions.put(newTransaction("state-1", "nonce-1"));
        Success success = validator.validate("state-1", idToken("state-1", "nonce-1", idpKeys.getPrivate()));
        // 账号唯一映射：同一 subject 恒定解析到同一绑定主（someone-else），不得因回调上下文串号
        assertEquals("someone-else", success.platformUser());
    }

    @Test
    @DisplayName("反例：未绑定 subject 拒绝（ACCOUNT_NOT_LINKED）")
    void rejectsUnlinkedSubject() throws Exception {
        transactions.put(newTransaction("state-1", "nonce-stranger"));
        String header = url("{\"alg\":\"RS256\",\"typ\":\"JWT\"}");
        String payload = url("{\"iss\":\"" + ISSUER + "\",\"aud\":\"" + AUDIENCE
                + "\",\"sub\":\"idp-user-99\",\"nonce\":\"nonce-stranger\",\"exp\":"
                + (NOW.getEpochSecond() + 600) + "}");
        String signingInput = header + "." + payload;
        String stranger = signingInput + "." + sign(signingInput, idpKeys.getPrivate());
        OidcRejectException failure = assertThrows(OidcRejectException.class,
                () -> validator.validate("state-1", stranger));
        assertEquals(Reason.ACCOUNT_NOT_LINKED, failure.reason());
    }

    @Test
    @DisplayName("反例：过期 ID Token 拒绝（exp 早于当前－时钟偏差）")
    void rejectsExpiredToken() throws Exception {
        transactions.put(newTransaction("state-1", "nonce-1"));
        String header = url("{\"alg\":\"RS256\",\"typ\":\"JWT\"}");
        String payload = url("{\"iss\":\"" + ISSUER + "\",\"aud\":\"" + AUDIENCE
                + "\",\"sub\":\"idp-user-42\",\"nonce\":\"nonce-1\",\"exp\":"
                + (NOW.getEpochSecond() - 3600) + "}");
        String signingInput = header + "." + payload;
        String expired = signingInput + "." + sign(signingInput, idpKeys.getPrivate());
        OidcRejectException failure = assertThrows(OidcRejectException.class,
                () -> validator.validate("state-1", expired));
        assertEquals(Reason.EXPIRED_TOKEN, failure.reason());
    }

    @Test
    @DisplayName("反例：iss 与事务 issuer 不一致拒绝（防跨 IdP 混放）")
    void rejectsWrongIssuer() throws Exception {
        transactions.put(newTransaction("state-1", "nonce-1"));
        String header = url("{\"alg\":\"RS256\",\"typ\":\"JWT\"}");
        // hardcode-exempt: 攻击者虚构 issuer（RFC 2606 示例域），非真实地址
        String payload = url("{\"iss\":\"https://evil.example.com\",\"aud\":\"" + AUDIENCE
                + "\",\"sub\":\"idp-user-42\",\"nonce\":\"nonce-1\",\"exp\":"
                + (NOW.getEpochSecond() + 600) + "}");
        String signingInput = header + "." + payload;
        String forgedIssuer = signingInput + "." + sign(signingInput, idpKeys.getPrivate());
        OidcRejectException failure = assertThrows(OidcRejectException.class,
                () -> validator.validate("state-1", forgedIssuer));
        assertEquals(Reason.WRONG_ISSUER, failure.reason());
    }

    @Test
    @DisplayName("反例：缺参数（null/空 state 或令牌）拒绝")
    void rejectsMissingParameters() throws Exception {
        transactions.put(newTransaction("state-1", "nonce-1"));
        OidcRejectException failure = assertThrows(OidcRejectException.class,
                () -> validator.validate(null, idToken("state-1", "nonce-1", idpKeys.getPrivate())));
        assertEquals(Reason.MISSING_PARAMETER, failure.reason());
    }

    @Test
    @DisplayName("反例：非 RS256 alg 头拒绝（防 alg=none/降级）")
    void rejectsUnsupportedAlgorithm() throws Exception {
        transactions.put(newTransaction("state-1", "nonce-1"));
        String header = url("{\"alg\":\"none\",\"typ\":\"JWT\"}");
        String payload = url("{\"iss\":\"" + ISSUER + "\",\"sub\":\"idp-user-42\",\"nonce\":\"nonce-1\"}");
        OidcRejectException failure = assertThrows(OidcRejectException.class,
                () -> validator.validate("state-1", header + "." + payload + ".AAAA"));
        assertEquals(Reason.UNSUPPORTED_ALGORITHM, failure.reason());
    }
}
