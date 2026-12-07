package cn.hermitix.pmp.auth;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TotpVerifierTest {
    private static final String SECRET =
            Base64.getEncoder().encodeToString("0123456789abcdef0123".getBytes());
    private final TotpVerifier verifier = new TotpVerifier();

    @Test
    @DisplayName("正例：当前 step 生成的码现场通过")
    void acceptsCurrentStepCode() {
        long counter = Instant.now().getEpochSecond() / TotpVerifier.DEFAULT_STEP_SECONDS;
        String code = verifier.codeAt(SECRET, counter);
        assertTrue(verifier.verify(code, SECRET));
    }

    @Test
    @DisplayName("反例：错码拒绝")
    void rejectsWrongCode() {
        String wrong = verifier.codeAt(SECRET, 42).equals("000000") ? "111111" : "000000";
        assertFalse(verifier.verify(wrong, SECRET));
    }

    @Test
    @DisplayName("正例：窗口内上一步的码通过（±1 step 容差）")
    void acceptsPreviousStepWithinWindow() {
        Instant base = Instant.parse("2026-12-07T10:00:17Z");
        long counter = base.getEpochSecond() / TotpVerifier.DEFAULT_STEP_SECONDS;
        String code = verifier.codeAt(SECRET, counter - 1);
        assertTrue(verifier.verifyAt(code, SECRET, base));
    }

    @Test
    @DisplayName("反例：窗口外（两步前）的码拒绝")
    void rejectsExpiredStepBeyondWindow() {
        Instant base = Instant.parse("2026-12-07T10:00:17Z");
        long counter = base.getEpochSecond() / TotpVerifier.DEFAULT_STEP_SECONDS;
        String stale = verifier.codeAt(SECRET, counter - 2);
        assertFalse(verifier.verifyAt(stale, SECRET, base));
    }

    @Test
    @DisplayName("反例：另一个密钥的码拒绝（防跨用户复用）")
    void rejectsOtherSecretCode() {
        String other = Base64.getEncoder().encodeToString("fedcba98765432100123".getBytes());
        long counter = Instant.now().getEpochSecond() / TotpVerifier.DEFAULT_STEP_SECONDS;
        assertFalse(verifier.verify(verifier.codeAt(other, counter), SECRET));
    }

    @Test
    @DisplayName("反例：非六位/非数字/null 一律拒（fail-closed）")
    void rejectsMalformedCodes() {
        assertFalse(verifier.verify("12345", SECRET));
        assertFalse(verifier.verify("1234567", SECRET));
        assertFalse(verifier.verify("12ab56", SECRET));
        assertFalse(verifier.verify(null, SECRET));
        assertFalse(verifier.verify("123456", null));
    }

    @Test
    @DisplayName("反例：短/非法密钥串拒绝（禁把解码错当通过）")
    void rejectsBadSecrets() {
        long counter = Instant.now().getEpochSecond() / TotpVerifier.DEFAULT_STEP_SECONDS;
        String code = verifier.codeAt(SECRET, counter);
        assertFalse(verifier.verify(code, "abc!not-base64"));
        assertFalse(verifier.verify(code, Base64.getEncoder().encodeToString("short".getBytes())));
    }
}
