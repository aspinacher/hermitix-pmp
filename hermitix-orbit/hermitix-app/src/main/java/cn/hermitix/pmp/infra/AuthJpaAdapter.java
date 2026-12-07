package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.auth.AuthenticationService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface AuthUserJpaRepository extends JpaRepository<AuthUserEntity, String> {
}

interface AuthSessionJpaRepository extends JpaRepository<AuthSessionEntity, String> {
}

interface AuthRiskJpaRepository extends JpaRepository<AuthRiskEntity, String> {
}

/**
 * Q1-P5：auth 域 JPA 适配器（UserStore＋SessionStore＋RiskStore 三端口合一）。
 * 启用开关：hermitix.persistence.auth=jpa（缺省 memory）。
 * 风控记录主键＝username/at 串（append-only）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.auth", havingValue = "jpa")
class AuthJpaAdapter implements AuthenticationService.UserStore, AuthenticationService.RiskStore {
    private final AuthUserJpaRepository users;
    private final AuthSessionJpaRepository sessions;
    private final AuthRiskJpaRepository risks;

    AuthJpaAdapter(AuthUserJpaRepository users, AuthSessionJpaRepository sessions,
            AuthRiskJpaRepository risks) {
        this.users = users;
        this.sessions = sessions;
        this.risks = risks;
    }

    @Override
    public Optional<AuthenticationService.UserRecord> find(String username) {
        return users.findById(username).map(e -> new AuthenticationService.UserRecord(
                e.username, e.passwordHash, e.totpSecret, e.enabled));
    }

    /** SessionStore 组合实现（find 签名与 UserStore 冲突，内聚类隔离）。 */
    public final class Sessions implements AuthenticationService.SessionStore {
        @Override
        public void put(AuthenticationService.Session session) {
            AuthSessionEntity e = new AuthSessionEntity();
            e.token = session.token();
            e.username = session.username();
            e.issuedAt = session.issuedAt();
            e.expiresAt = session.expiresAt();
            e.admin = session.admin();
            sessions.save(e);
        }

        @Override
        public Optional<AuthenticationService.Session> find(String token) {
            return sessions.findById(token).map(e -> new AuthenticationService.Session(
                    e.token, e.username, e.issuedAt, e.expiresAt, e.admin));
        }

        @Override
        public void revoke(String token) {
            sessions.deleteById(token);
        }
    }

    public Sessions sessions() {
        return new Sessions();
    }

    @Override
    public void record(AuthenticationService.RiskRecord riskRecord) {
        AuthRiskEntity e = new AuthRiskEntity();
        e.id = riskRecord.username() + "/" + riskRecord.at();
        e.username = riskRecord.username();
        e.reason = riskRecord.reason().name();
        e.at = riskRecord.at();
        e.source = riskRecord.source();
        risks.save(e);
    }

    /** 测试/管理用：全部用户（种子幂等检查）。 */
    public List<AuthenticationService.UserRecord> allUsers() {
        return users.findAll().stream().map(e -> new AuthenticationService.UserRecord(
                e.username, e.passwordHash, e.totpSecret, e.enabled)).toList();
    }

    /** 种子（幂等：已有用户即跳过——IR-13 可重复初始化）。 */
    public void seedUser(String username, String passwordHash, String totpSecret) {
        if (users.findById(username).isEmpty()) {
            AuthUserEntity e = new AuthUserEntity();
            e.username = username;
            e.passwordHash = passwordHash;
            e.totpSecret = totpSecret;
            e.enabled = true;
            users.save(e);
        }
    }

    /** 无效会话清理（过期即清——IR 会话治理）。 */
    public int purgeExpiredSessions(Instant now) {
        int purged = 0;
        for (AuthSessionEntity e : sessions.findAll()) {
            if (e.expiresAt != null && now.isAfter(e.expiresAt)) {
                sessions.delete(e);
                purged++;
            }
        }
        return purged;
    }
}
