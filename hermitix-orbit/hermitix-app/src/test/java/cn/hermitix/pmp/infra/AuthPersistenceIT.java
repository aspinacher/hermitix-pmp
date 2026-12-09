package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import cn.hermitix.pmp.auth.AuthenticationService;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * auth 域持久化贯通验证（2026-12-08 治理批）。
 *
 * <p>背景：本 IT 之前，{@code AuthController} 永远使用内存实现——即便开启
 * {@code hermitix.persistence.auth=jpa}，用户/会话/风控也只存内存，重启全部丢失，
 * {@code AuthJpaAdapter} 成为死代码。本 IT 证明控制器在 jpa 模式下真正消费
 * **生效持久化仓**：会话落库可回读、种子落库、登出撤销落库、风控 append-only 落库。
 */
@SpringBootTest(properties = {
        "hermitix.persistence.auth=jpa",
        "spring.datasource.url=jdbc:h2:mem:auth-persist;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop",
})
@AutoConfigureMockMvc
class AuthPersistenceIT {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AuthJpaAdapter adapter;

    private String totpNow() {
        long counter = Instant.now().getEpochSecond() / 30;
        String secret = java.util.Base64.getEncoder().encodeToString("0123456789abcdef0123".getBytes());
        return new cn.hermitix.pmp.auth.TotpVerifier().codeAt(secret, counter);
    }

    private String loginToken() throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"zhangqm\",\"password\":\"Passw0rd-2026\",\"totp\":\""
                                + totpNow() + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return result.getResponse().getContentAsString().replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
    }

    @Test
    @DisplayName("正例：jpa 模式登录产生的会话落库（适配器可回读，禁只存内存）")
    void loginSessionPersisted() throws Exception {
        String token = loginToken();

        assertTrue(adapter.sessions().find(token).isPresent(),
                "登录会话应落库（此前 AuthController 永远用内存仓，适配器是死代码）");
    }

    @Test
    @DisplayName("正例：jpa 模式种子账号落库且幂等（禁覆盖存量口令哈希）")
    void demoUserSeededPersistently() {
        assertEquals(1, adapter.allUsers().stream()
                .filter(u -> u.username().equals("zhangqm")).count());
        String hashBefore = adapter.find("zhangqm").orElseThrow().passwordHash();

        // 二次种子（应用就绪事件可能重复触发）不得覆盖存量
        adapter.seedUser("zhangqm", "other-hash", "other-secret");

        assertEquals(hashBefore, adapter.find("zhangqm").orElseThrow().passwordHash());
    }

    @Test
    @DisplayName("正例：登出撤销会话且撤销落库（禁只在内存删掉）")
    void logoutRevokesPersistedSession() throws Exception {
        String token = loginToken();
        assertTrue(adapter.sessions().find(token).isPresent());

        mvc.perform(post("/api/v1/auth/logout").header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());

        assertFalse(adapter.sessions().find(token).isPresent(), "登出后持久化会话应被撤销");
    }

    @Test
    @DisplayName("反例：登录失败的风控记录落库（append-only，重启不丢）")
    void failedLoginRiskPersisted() throws Exception {
        long before = adapter.allRisks().size();

        mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"zhangqm\",\"password\":\"wrong-password\",\"totp\":\"000000\"}"))
                .andExpect(status().isUnauthorized());

        assertEquals(before + 1, adapter.allRisks().size(), "登录失败应落一条风控记录");
        AuthenticationService.RiskRecord record = adapter.allRisks().get(adapter.allRisks().size() - 1);
        assertEquals("zhangqm", record.username());
        assertEquals(AuthenticationService.FailureReason.BAD_PASSWORD, record.reason());
    }

    @Test
    @DisplayName("正例：会话自检经控制器走持久化仓（跨重启语义：令牌仍有效）")
    void sessionCheckUsesPersistedStore() throws Exception {
        String token = loginToken();

        mvc.perform(get("/api/v1/auth/session").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("zhangqm"));
    }
}
