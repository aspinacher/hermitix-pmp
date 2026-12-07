package cn.hermitix.pmp;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import cn.hermitix.pmp.auth.InMemoryAuthStores;
import cn.hermitix.pmp.auth.PasswordHasher;
import cn.hermitix.pmp.auth.TotpVerifier;
import java.time.Instant;
import java.util.Base64;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
class AuthControllerTest {
    private static final String SECRET =
            Base64.getEncoder().encodeToString("0123456789abcdef0123".getBytes());

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AuthController controller;

    private String currentTotp() {
        long counter = Instant.now().getEpochSecond() / TotpVerifier.DEFAULT_STEP_SECONDS;
        return new TotpVerifier().codeAt(SECRET, counter);
    }

    @Test
    @DisplayName("正例：正确凭据登录返回 200＋token")
    void loginSucceeds() throws Exception {
        mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"zhangqm\",\"password\":\"Passw0rd-2026\",\"totp\":\""
                                + currentTotp() + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isString())
                .andExpect(jsonPath("$.username").value("zhangqm"));
    }

    @Test
    @DisplayName("反例：口令错返回 401＋统一消息（禁区分用户不存在）")
    void loginFailsUniformly() throws Exception {
        mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"zhangqm\",\"password\":\"wrong\",\"totp\":\""
                                + currentTotp() + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("用户名或口令或验证码错误"));
    }

    @Test
    @DisplayName("反例：无 Authorization 头查会话返回 401")
    void sessionWithoutTokenIsUnauthorized() throws Exception {
        mvc.perform(get("/api/v1/auth/session"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("正反闭环：登录→session 200→logout 204→session 401（服务端撤销生效）")
    void logoutRevokesOnServerSide() throws Exception {
        MvcResult login = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"zhangqm\",\"password\":\"Passw0rd-2026\",\"totp\":\""
                                + currentTotp() + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String body = login.getResponse().getContentAsString();
        String token = body.replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
        mvc.perform(get("/api/v1/auth/session").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("zhangqm"));
        mvc.perform(post("/api/v1/auth/logout").header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());
        // 反例核心：撤销后旧令牌立即失效（服务端语义，非前端丢弃）
        mvc.perform(get("/api/v1/auth/session").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }
}
