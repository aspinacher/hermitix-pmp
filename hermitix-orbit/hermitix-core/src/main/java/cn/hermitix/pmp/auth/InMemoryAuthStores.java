package cn.hermitix.pmp.auth;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存实现的认证端口集合（开发态/测试夹具）。
 *
 * <p>单 JVM 内可重复、零外部依赖；生产持久化实现（切片 DDL＋可重复初始化，IR-13）
 * 另行落地前，本类不进入生产装配（禁当持久层代餐）。
 */
public final class InMemoryAuthStores {
    private final Map<String, AuthenticationService.UserRecord> users = new ConcurrentHashMap<>();
    private final Map<String, AuthenticationService.Session> sessions = new ConcurrentHashMap<>();
    private final List<AuthenticationService.RiskRecord> risks = new ArrayList<>();

    public InMemoryAuthStores user(String username, String passwordHash, String totpSecret) {
        users.put(username, new AuthenticationService.UserRecord(username, passwordHash, totpSecret, true));
        return this;
    }

    public final class Users implements AuthenticationService.UserStore {
        @Override
        public Optional<AuthenticationService.UserRecord> find(String username) {
            return Optional.ofNullable(users.get(username));
        }
    }

    public final class Sessions implements AuthenticationService.SessionStore {
        @Override
        public void put(AuthenticationService.Session session) {
            sessions.put(session.token(), session);
        }

        @Override
        public Optional<AuthenticationService.Session> find(String token) {
            return Optional.ofNullable(sessions.get(token));
        }

        @Override
        public void revoke(String token) {
            sessions.remove(token);
        }
    }

    public final class Risks implements AuthenticationService.RiskStore {
        @Override
        public synchronized void record(AuthenticationService.RiskRecord riskRecord) {
            risks.add(riskRecord);
        }

        public synchronized List<AuthenticationService.RiskRecord> snapshot() {
            return new ArrayList<>(risks);
        }
    }

    public Users users() {
        return new Users();
    }

    public Sessions sessions() {
        return new Sessions();
    }

    public Risks risks() {
        return new Risks();
    }

    /** 测试断言用：最近一条风控记录。 */
    public AuthenticationService.RiskRecord latestRisk() {
        List<AuthenticationService.RiskRecord> all = risks().snapshot();
        return all.isEmpty() ? null : all.get(all.size() - 1);
    }
}
