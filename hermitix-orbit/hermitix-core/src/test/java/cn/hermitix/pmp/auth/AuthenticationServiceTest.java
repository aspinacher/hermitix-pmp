package cn.hermitix.pmp.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AuthenticationServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");
    private static final String SECRET =
            Base64.getEncoder().encodeToString("0123456789abcdef0123".getBytes());

    private InMemoryAuthStores stores;
    private AuthenticationService service;
    private String passwordHash;

    @BeforeEach
    void setUp() {
        stores = new InMemoryAuthStores();
        PasswordHasher hasher = new PasswordHasher(1000);
        passwordHash = hasher.hash("Passw0rd-2026");
        stores.user("zhangqm", passwordHash, SECRET);
        service = new AuthenticationService(stores.users(), stores.sessions(), stores.risks(),
                hasher, new TotpVerifier(), NOW);
    }

    private String currentCode() {
        long counter = NOW.getEpochSecond() / TotpVerifier.DEFAULT_STEP_SECONDS;
        return new TotpVerifier().codeAt(SECRET, counter);
    }

    @Test
    @DisplayName("正例：正确口令＋当前 TOTP 登录成功并签发会话")
    void logsInWithCorrectCredentials() throws Exception {
        AuthenticationService.Session session =
                service.login("zhangqm", "Passw0rd-2026", currentCode(), "web");
        assertNotNull(session.token());
        assertEquals("zhangqm", session.username());
        assertTrue(NOW.isBefore(session.expiresAt()));
    }

    @Test
    @DisplayName("反例：口令错→拒登＋风控留痕＋消息不区分原因")
    void wrongPasswordIsRejectedAndRecorded() {
        AuthenticationService.AuthenticationException failure = assertThrows(
                AuthenticationService.AuthenticationException.class,
                () -> service.login("zhangqm", "wrong", currentCode(), "web"));
        assertEquals(AuthenticationService.FailureReason.BAD_PASSWORD, failure.reason());
        assertEquals("用户名或口令或验证码错误", failure.getMessage());
        AuthenticationService.RiskRecord risk = stores.latestRisk();
        assertNotNull(risk);
        assertEquals(AuthenticationService.FailureReason.BAD_PASSWORD, risk.reason());
        assertEquals("zhangqm", risk.username());
    }

    @Test
    @DisplayName("反例：未知用户→拒登＋风控留痕 UNKNOWN_USER＋消息与口令错完全同款（禁账号枚举）")
    void unknownUserIsRejectedWithSameMessage() {
        AuthenticationService.AuthenticationException unknown = assertThrows(
                AuthenticationService.AuthenticationException.class,
                () -> service.login("ghost", "whatever", currentCode(), "web"));
        AuthenticationService.AuthenticationException wrong = assertThrows(
                AuthenticationService.AuthenticationException.class,
                () -> service.login("zhangqm", "whatever", currentCode(), "web"));
        assertEquals(unknown.getMessage(), wrong.getMessage());
        assertEquals(AuthenticationService.FailureReason.UNKNOWN_USER, unknown.reason());
        assertEquals(AuthenticationService.FailureReason.BAD_PASSWORD, wrong.reason());
        assertNotNull(stores.latestRisk());
    }

    @Test
    @DisplayName("反例：TOTP 错→拒登＋风控留痕 BAD_TOTP")
    void wrongTotpIsRejectedAndRecorded() {
        String bad = currentCode().equals("000000") ? "111111" : "000000";
        AuthenticationService.AuthenticationException failure = assertThrows(
                AuthenticationService.AuthenticationException.class,
                () -> service.login("zhangqm", "Passw0rd-2026", bad, "web"));
        assertEquals(AuthenticationService.FailureReason.BAD_TOTP, failure.reason());
        assertEquals(AuthenticationService.FailureReason.BAD_TOTP, stores.latestRisk().reason());
    }

    @Test
    @DisplayName("反例：登出后同一令牌立即失效（服务端撤销语义）")
    void logoutRevokesSessionImmediately() throws Exception {
        AuthenticationService.Session session =
                service.login("zhangqm", "Passw0rd-2026", currentCode(), "web");
        assertTrue(service.resolve(session.token()).isPresent());
        service.logout(session.token());
        Optional<AuthenticationService.Session> after = service.resolve(session.token());
        assertFalse(after.isPresent());
    }

    @Test
    @DisplayName("反例：过期会话 resolve 为空（禁持过期令牌续用）")
    void expiredSessionCannotBeResolved() throws Exception {
        AuthenticationService.Session session =
                service.login("zhangqm", "Passw0rd-2026", currentCode(), "web");
        AuthenticationService later = new AuthenticationService(stores.users(), stores.sessions(),
                stores.risks(), new PasswordHasher(1000), new TotpVerifier(),
                NOW.plus(9, ChronoUnit.HOURS));
        assertFalse(later.resolve(session.token()).isPresent());
    }

    @Test
    @DisplayName("反例：空/null 令牌与乱码令牌一律解析为空")
    void blankTokensResolveToEmpty() {
        assertFalse(service.resolve(null).isPresent());
        assertFalse(service.resolve("").isPresent());
        assertFalse(service.resolve("no-such-token").isPresent());
    }
}
