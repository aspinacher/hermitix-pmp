package cn.hermitix.pmp.auth;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * OIDC 回调校验（FR-M01 验收点：state、nonce、签名与账号唯一映射四关）。
 *
 * <p>任一关不过即整体拒绝（fail-closed，禁部分放行）：state（一次性事务防重放）→
 * nonce（防令牌替换）→ 签名（IdP 公钥验 RS256 JWS）→ 账号唯一映射（subject 与平台账号一对一）。
 * 拒绝一律抛 {@link OidcRejectException}，reason 用枚举；时钟偏差 MAX_CLOCK_SKEW_SECONDS 兜底。
 */
public final class OidcCallbackValidator {
    public static final long MAX_CLOCK_SKEW_SECONDS = 120;
    public static final String ALGORITHM = "RS256";

    /** 拒绝原因（调用方按枚举处置；禁把原始异常细节外发）。 */
    public enum Reason {
        MISSING_PARAMETER, MALFORMED_TOKEN, UNSUPPORTED_ALGORITHM,
        BAD_SIGNATURE, EXPIRED_TOKEN, WRONG_ISSUER, WRONG_AUDIENCE,
        UNKNOWN_STATE, NONCE_MISMATCH, WRONG_ISSUER_FOR_STATE,
        SUBJECT_BOUND_TO_OTHER_USER, ACCOUNT_NOT_LINKED
    }

    public static final class OidcRejectException extends Exception {
        private static final long serialVersionUID = 1L;
        private final Reason reason;

        public OidcRejectException(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }
    /** 授权事务（一次性，防重放）。 */
    public interface TransactionStore {
        Optional<Transaction> consume(String state);
        void put(Transaction transaction);
    }

    /** IdP 公钥供给（实现经 JWKS 端点拉取/缓存；测试用内存钥对）。 */
    public interface IdpKeyProvider {
        PublicKey currentSigningKey(String issuer);
    }

    /** subject 与平台账号绑定表。 */
    public interface AccountLinkStore {
        String platformUserFor(String issuer, String subject);
    }

    public record Transaction(String state, String nonce, String issuer, Instant expiresAt) {
    }

    public record Success(String issuer, String subject, String platformUser, Map<String, String> claims) {
    }

    private final TransactionStore transactionStore;
    private final IdpKeyProvider keyProvider;
    private final AccountLinkStore accountLinks;
    private final String expectedAudience;
    private final Instant now;

    public OidcCallbackValidator(TransactionStore transactionStore, IdpKeyProvider keyProvider,
            AccountLinkStore accountLinks, String expectedAudience) {
        this(transactionStore, keyProvider, accountLinks, expectedAudience, Instant.now());
    }

    /** now 可注入（测试时钟），生产用无参构造。 */
    public OidcCallbackValidator(TransactionStore transactionStore, IdpKeyProvider keyProvider,
            AccountLinkStore accountLinks, String expectedAudience, Instant now) {
        this.transactionStore = transactionStore;
        this.keyProvider = keyProvider;
        this.accountLinks = accountLinks;
        this.expectedAudience = expectedAudience;
        this.now = now;
    }

    /** 回调验签、绑号；成功返回已绑定的平台账号。 */
    public Success validate(String state, String idToken) throws OidcRejectException {
        if (state == null || state.isBlank() || idToken == null || idToken.isBlank()) {
            throw new OidcRejectException(Reason.MISSING_PARAMETER);
        }
        Transaction transaction = transactionStore.consume(state)
                .orElseThrow(() -> new OidcRejectException(Reason.UNKNOWN_STATE));
        if (now.isAfter(transaction.expiresAt().plusSeconds(MAX_CLOCK_SKEW_SECONDS))) {
            throw new OidcRejectException(Reason.UNKNOWN_STATE);
        }
        String[] segments = idToken.split("\\.");
        if (segments.length != 3) {
            throw new OidcRejectException(Reason.MALFORMED_TOKEN);
        }
        String header = decodeJson(segments[0], Reason.MALFORMED_TOKEN);
        String payload = decodeJson(segments[1], Reason.MALFORMED_TOKEN);
        if (!ALGORITHM.equals(stringClaim(header, "alg"))) {
            throw new OidcRejectException(Reason.UNSUPPORTED_ALGORITHM);
        }
        PublicKey key = keyProvider.currentSigningKey(transaction.issuer());
        if (key == null) {
            throw new OidcRejectException(Reason.WRONG_ISSUER_FOR_STATE);
        }
        byte[] signed = (segments[0] + "." + segments[1]).getBytes(StandardCharsets.UTF_8);
        if (!verifyRs256(key, signed, segments[2])) {
            throw new OidcRejectException(Reason.BAD_SIGNATURE);
        }
        String issuer = stringClaim(payload, "iss");
        if (!transaction.issuer().equals(issuer)) {
            throw new OidcRejectException(Reason.WRONG_ISSUER);
        }
        String audience = stringClaim(payload, "aud");
        if (expectedAudience != null && !expectedAudience.equals(audience)) {
            throw new OidcRejectException(Reason.WRONG_AUDIENCE);
        }
        Instant expiresAt = instantClaim(payload, "exp");
        if (expiresAt == null) {
            throw new OidcRejectException(Reason.MALFORMED_TOKEN);
        }
        if (now.isAfter(expiresAt.plusSeconds(MAX_CLOCK_SKEW_SECONDS))) {
            throw new OidcRejectException(Reason.EXPIRED_TOKEN);
        }
        String nonce = stringClaim(payload, "nonce");
        if (!constantEquals(nonce, transaction.nonce())) {
            throw new OidcRejectException(Reason.NONCE_MISMATCH);
        }
        String subject = stringClaim(payload, "sub");
        if (subject == null || subject.isBlank()) {
            throw new OidcRejectException(Reason.MALFORMED_TOKEN);
        }
        String boundUser = accountLinks.platformUserFor(issuer, subject);
        if (boundUser == null) {
            throw new OidcRejectException(Reason.ACCOUNT_NOT_LINKED);
        }
        Map<String, String> claims = new LinkedHashMap<>();
        claims.put("sub", subject);
        claims.put("iss", issuer);
        String email = stringClaim(payload, "email");
        if (email != null) {
            claims.put("email", email);
        }
        return new Success(issuer, subject, boundUser, claims);
    }

    private static String decodeJson(String segment, Reason onFailure) throws OidcRejectException {
        try {
            return new String(Base64.getUrlDecoder().decode(segment), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException exception) {
            throw new OidcRejectException(onFailure);
        }
    }

    /** 极简 JSON 串值提取（ID Token 载荷结构固定；禁引全量 JSON 库）。 */
    private static String stringClaim(String json, String key) {
        String needle = "\"" + key + "\":\"";
        int start = json.indexOf(needle);
        if (start < 0) {
            return null;
        }
        int from = start + needle.length();
        int end = json.indexOf('"', from);
        if (end < 0) {
            return null;
        }
        return json.substring(from, end);
    }

    private static Instant instantClaim(String json, String key) {
        String raw = numericClaim(json, key);
        if (raw == null) {
            return null;
        }
        try {
            return Instant.ofEpochSecond(Long.parseLong(raw));
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private static String numericClaim(String json, String key) {
        String needle = "\"" + key + "\":";
        int start = json.indexOf(needle);
        if (start < 0) {
            return null;
        }
        int from = start + needle.length();
        int end = from;
        while (end < json.length() && (Character.isDigit(json.charAt(end)) || json.charAt(end) == '-')) {
            end++;
        }
        return json.substring(from, end);
    }

    private static boolean verifyRs256(PublicKey key, byte[] signed, String signature) {
        try {
            byte[] sig = Base64.getUrlDecoder().decode(signature);
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(key);
            verifier.update(signed);
            return verifier.verify(sig);
        } catch (IllegalArgumentException | GeneralSecurityException exception) {
            return false;
        }
    }

    private static boolean constantEquals(String left, String right) {
        if (left == null || right == null) {
            return false;
        }
        return MessageDigest.isEqual(left.getBytes(StandardCharsets.UTF_8),
                right.getBytes(StandardCharsets.UTF_8));
    }
}
