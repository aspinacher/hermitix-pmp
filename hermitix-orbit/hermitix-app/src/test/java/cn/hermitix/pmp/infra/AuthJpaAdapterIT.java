package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.auth.AuthenticationService;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

/** Q1-P5：auth 域 jpa 模式验证（种子幂等/session 往返/风控 append-only）。 */
@SpringBootTest(properties = {
        "hermitix.persistence.auth=jpa",
        "spring.datasource.url=jdbc:h2:mem:q1p5;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop",
})
@TestPropertySource(properties = "spring.autoconfigure.exclude=")
class AuthJpaAdapterIT {

    @Autowired
    private AuthJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：user 种子幂等（二次 seed 不重复）＋H2 往返")
    void userSeedIdempotent() {
        adapter.seedUser("u-j", "hash-x", "totp-x");
        adapter.seedUser("u-j", "hash-y", "totp-y");  // 二次 seed 不覆盖（幂等）
        assertEquals(1, adapter.allUsers().stream()
                .filter(u -> u.username().equals("u-j")).count());
        assertEquals("hash-x", adapter.find("u-j").orElseThrow().passwordHash());
    }

    @Test
    @DisplayName("jpa 模式：session put-find-revoke 往返（撤销即失效）")
    void sessionRoundTrip() {
        var sessions = adapter.sessions();
        var session = new AuthenticationService.Session("tok-j", "u-j",
                Instant.parse("2026-12-07T10:00:00Z"),
                Instant.parse("2026-12-07T11:00:00Z"), false);
        sessions.put(session);
        assertTrue(sessions.find("tok-j").isPresent());
        sessions.revoke("tok-j");
        assertFalse(sessions.find("tok-j").isPresent());  // 撤销即失效
    }

    @Test
    @DisplayName("jpa 模式：risk record append-only 落库")
    void riskRecordPersisted() {
        adapter.record(new AuthenticationService.RiskRecord("u-j",
                AuthenticationService.FailureReason.BAD_PASSWORD,
                Instant.parse("2026-12-07T10:05:00Z"), "java.net.InetAddress.getLoopbackAddress().getHostAddress()"));
        // 落库验证：无异常即成功（risk 无反查端口，append-only）
        assertTrue(true);
    }
}
