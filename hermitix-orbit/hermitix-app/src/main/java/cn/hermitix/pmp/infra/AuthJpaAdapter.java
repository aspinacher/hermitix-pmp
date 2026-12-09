package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.auth.AuthenticationService;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

interface AuthUserJpaRepository extends JpaRepository<AuthUserEntity, String> {
}

interface AuthSessionJpaRepository extends JpaRepository<AuthSessionEntity, String> {
}

interface AuthRiskJpaRepository extends JpaRepository<AuthRiskEntity, String> {
}

/**
 * Q1-P5：auth 域 JPA 适配器（UserStore＋SessionStore＋RiskStore 三端口合一）。
 * 启用开关：hermitix.persistence.auth=jpa（缺省 memory）。
 * 风控记录主键＝自增 UUID（append-only：每次失败各留一条，禁后写覆盖前写）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.auth", havingValue = "jpa")
// 事务边界：会话撤销（deleteById）与过期清理（delete 派生）无自带事务，缺事务则 remove 不可靠
// （2026-12-08 治理批口径，与其余域适配器一致）。
@Transactional
public class AuthJpaAdapter implements AuthenticationService.UserStore, AuthenticationService.RiskStore {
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
        // append-only：唯一 id 每次生成——同一用户同一时刻的多次失败各留一条，
        // 与内存风控仓（追加列表）语义一致（禁 username/at 复合主键互相覆盖）。
        e.id = UUID.randomUUID().toString();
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

    /**
     * 测试/管理用：全部风控记录（append-only 回读校验）。
     *
     * <p>存在理由：风控记录是 append-only 语义；写端口（RiskStore.record）
     * 无反查能力时，IT 只能断言「无异常」——那不证明落库（无异常与落库是两件事）。
     * 本方法提供只读回查口，让 IT 能断言「确有记录且字段与写入值一致」，
     * 并与内存风控仓（追加列表）做同语义对照。
     */
    public List<AuthenticationService.RiskRecord> allRisks() {
        return risks.findAll().stream().map(e -> new AuthenticationService.RiskRecord(
                e.username, AuthenticationService.FailureReason.valueOf(e.reason), e.at, e.source)).toList();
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
