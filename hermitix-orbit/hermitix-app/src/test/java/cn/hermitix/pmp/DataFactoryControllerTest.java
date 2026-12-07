package cn.hermitix.pmp;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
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
class DataFactoryControllerTest {
    @Autowired
    private MockMvc mvc;

    private String token(String username, String password) throws Exception {
        long counter = Instant.now().getEpochSecond() / 30;
        String secret = java.util.Base64.getEncoder().encodeToString("0123456789abcdef0123".getBytes());
        String code = new cn.hermitix.pmp.auth.TotpVerifier().codeAt(secret, counter);
        MvcResult result = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password
                                + "\",\"totp\":\"" + code + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return result.getResponse().getContentAsString().replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
    }

    private String zhang() throws Exception {
        return token("zhangqm", "Passw0rd-2026");
    }

    @BeforeEach
    void login() throws Exception {
        zhang();
    }

    @Test
    @DisplayName("正反闭环：脚本→池→领取→重复领拒→释放→重领→数据行锚定来源")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + zhang();
        mvc.perform(post("/api/v1/testing/scripts").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"DS-T\",\"name\":\"建账号\",\"dsl\":\"create user\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/testing/pools/POOL-T/entries").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"u-1\",\"value\":\"userA\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/testing/pools/POOL-T/claims/u-1").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"claimant\":\"zhangqm\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/testing/pools/POOL-T/claims/u-1").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"claimant\":\"lisi\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("该取值已被领取（租约未释放）"));
        mvc.perform(post("/api/v1/testing/claims/CL-POOL-T-u-1/release").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.released").value(true));
        mvc.perform(post("/api/v1/testing/pools/POOL-T/claims/u-1").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"claimant\":\"lisi\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/testing/data-rows").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"ROW-T\",\"scriptCode\":\"DS-T\",\"claimId\":\"CL-POOL-T-u-1\",\"payload\":\"{}\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.scriptCode").value("DS-T"));
        mvc.perform(get("/api/v1/testing/data-rows").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
    }

    @Test
    @DisplayName("反例：重复释放 409（CLAIM_ALREADY_RELEASED）")
    void doubleReleaseRejected() throws Exception {
        String h = "Bearer " + zhang();
        mvc.perform(post("/api/v1/testing/pools/POOL-D/entries").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"key\":\"k-1\",\"value\":\"v\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/testing/pools/POOL-D/claims/k-1").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"claimant\":\"zhangqm\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/testing/claims/CL-POOL-D-k-1/release").header("Authorization", h))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/testing/claims/CL-POOL-D-k-1/release").header("Authorization", h))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("租约已释放，禁止重复释放"));
    }

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名领租约）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(post("/api/v1/testing/pools/POOL-X/claims/k-1"))
                .andExpect(status().isUnauthorized());
    }
}
