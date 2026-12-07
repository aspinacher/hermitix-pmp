package cn.hermitix.pmp.auth;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * 认证领域服务（FR-M01 平台壳与认证切片）。
 *
 * <p>编排口令＋TOTP 登录、会话签发/撤销与风控留痕；端口全部接口化（UserStore/SessionStore/
 * RiskStore），内存实现在 {@link InMemoryAuthStores}，持久化实现按切片 DDL 另行落地（增量的）。
 *
 * <p>三条安全口径（FR-M01 验收点直译）：
 * <ul>
 *   <li>登录失败留风控记录（含用户名、原因、时刻；禁记口令与 TOTP 码）；</li>
 *   <li>登出立即使服务端会话失效（revoke 语义，非前端丢弃）；</li>
 *   <li>失败消息一律同一（「用户名或口令或验证码错误」）——禁区分「用户不存在」与「口令错」，</li>
 *   防账号枚举侧信道。</li>
 * </ul>
 */
public final class AuthenticationService {
    /** 登录失败原因（风控记录用；外发消息禁含此细节）。 */
    public enum FailureReason {
        UNKNOWN_USER, BAD_PASSWORD, BAD_TOTP, USER_DISABLED
    }

    /** 凭证错（外发统一消息）。禁在消息里区分具体原因。 */
    public static final class AuthenticationException extends Exception {
        private static final long serialVersionUID = 1L;
        private final FailureReason reason;

        public AuthenticationException(FailureReason reason) {
            super("用户名或口令或验证码错误");
            this.reason = reason;
        }

        public FailureReason reason() {
            return reason;
        }
    }

    public record UserRecord(String username, String passwordHash, String totpSecret, boolean enabled) {
    }

    public record Session(String token, String username, Instant issuedAt, Instant expiresAt, boolean admin) {
    }

    public record RiskRecord(String username, FailureReason reason, Instant at, String source) {
    }

    public interface UserStore {
        Optional<UserRecord> find(String username);
    }

    public interface SessionStore {
        void put(Session session);

        Optional<Session> find(String token);

        void revoke(String token);
    }

    public interface RiskStore {
        void record(RiskRecord riskRecord);
    }

    public static final long SESSION_TTL_SECONDS = 8 * 3600;

    private final UserStore userStore;
    private final SessionStore sessionStore;
    private final RiskStore riskStore;
    private final PasswordHasher passwordHasher;
    private final TotpVerifier totpVerifier;
    private final Instant now;

    public AuthenticationService(UserStore userStore, SessionStore sessionStore, RiskStore riskStore) {
        this(userStore, sessionStore, riskStore, new PasswordHasher(), new TotpVerifier(), Instant.now());
    }

    /** now 可注入（测试时钟）。 */
    public AuthenticationService(UserStore userStore, SessionStore sessionStore, RiskStore riskStore,
            PasswordHasher passwordHasher, TotpVerifier totpVerifier, Instant now) {
        this.userStore = userStore;
        this.sessionStore = sessionStore;
        this.riskStore = riskStore;
        this.passwordHasher = passwordHasher;
        this.totpVerifier = totpVerifier;
        this.now = now;
    }

    /**
     * 口令＋TOTP 登录。
     *
     * <p>全部失败路径：写风控记录＋抛统一消息的 AuthenticationException；成功：签发会话。
     * 用户不存在也要走一遍哈希校验（防时序侧信道告密「用户不存在」——成本换安全）。
     */
    public Session login(String username, String password, String totpCode, String source)
            throws AuthenticationException {
        Optional<UserRecord> found = userStore.find(username);
        if (found.isEmpty()) {
            riskStore.record(new RiskRecord(username, FailureReason.UNKNOWN_USER, now, source));
            // 对不存在的用户也执行一次哈希，抹平时序（虚拟凭据恒定算法成本）
            passwordHasher.verify(password == null ? "" : password, DUMMY_HASH);
            throw new AuthenticationException(FailureReason.UNKNOWN_USER);
        }
        UserRecord user = found.get();
        if (!user.enabled()) {
            riskStore.record(new RiskRecord(username, FailureReason.USER_DISABLED, now, source));
            throw new AuthenticationException(FailureReason.USER_DISABLED);
        }
        if (!passwordHasher.verify(password == null ? "" : password, user.passwordHash())) {
            riskStore.record(new RiskRecord(username, FailureReason.BAD_PASSWORD, now, source));
            throw new AuthenticationException(FailureReason.BAD_PASSWORD);
        }
        if (!totpVerifier.verifyAt(totpCode, user.totpSecret(), now)) {
            riskStore.record(new RiskRecord(username, FailureReason.BAD_TOTP, now, source));
            throw new AuthenticationException(FailureReason.BAD_TOTP);
        }
        return issueSession(user);
    }

    private Session issueSession(UserRecord user) {
        String token = UUID.randomUUID().toString().replace("-", "");
        Session session = new Session(token, user.username(), now, now.plusSeconds(SESSION_TTL_SECONDS),
                "admin".equals(user.username()));
        sessionStore.put(session);
        return session;
    }

    /** 登出：立即撤销服务端会话（FR-M01「登出立即使服务端会话失效」）。 */
    public void logout(String token) {
        sessionStore.revoke(token);
    }

    /**
     * 会话解析（受保护请求链每次调用）。
     *
     * <p>返回空＝无效/已撤销/已过期（调用方统一 401，消息禁区分三态）。
     */
    public Optional<Session> resolve(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        return sessionStore.find(token)
                .filter(session -> now.isBefore(session.expiresAt()));
    }

    /**
     * 虚拟凭据（常量时间校准用）。DUMMY_HASH 必须与真实哈希同算法同轮数，
     * 否则时序差本身就泄露「用户不存在」。
     */
    private static final String DUMMY_HASH =
            "pbkdf2-sha256$210000$AAAAAAAAAAAAAAAAAAAAAA$AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
}
