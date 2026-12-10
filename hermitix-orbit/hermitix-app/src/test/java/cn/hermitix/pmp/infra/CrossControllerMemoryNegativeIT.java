package cn.hermitix.pmp.infra;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
 * Q1-P6 对照组：内存模式下同场景应失败（证 IT 不是恒真——「互通」是真改善不是巧合）。
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:q1p6neg;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
class CrossControllerMemoryNegativeIT {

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

    @Test
    @DisplayName("对照组：内存模式下建用例后提交评审必失败（证 Q1-P6 改善为真）")
    void memoryModeIsolatesControllers() throws Exception {
        String token = token("zhangqm", "Passw0rd-2026");
        mvc.perform(post("/api/v1/testing/cases")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CASE-NEG\",\"title\":\"对照\",\"module\":\"M01\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isCreated());
        // 内存模式下 CaseReviewController 的种子里没有 CASE-NEG → 409
        mvc.perform(post("/api/v1/testing/cases/CASE-NEG/review-submission")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict());
    }
}
