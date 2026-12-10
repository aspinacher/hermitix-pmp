package cn.hermitix.pmp.infra;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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
 * Q1-P6：跨控制器数据互通验证（Q1 收官）。
 *
 * <p>反例证据（S10）：内存模式下 CaseController 与 CaseReviewController 各自
 * InMemoryRepository，同 Spring context 不共享——「建用例」后「提交评审」必失败
 * （评审侧种子里没有该用例）。
 *
 * <p>本 IT 证明：jpa 模式下两控制器走同一 H2 库——建用例后提交评审成功
 * （同库落盘即通，Q1 的核心承诺兑现）。
 */
@SpringBootTest(properties = {
        "hermitix.persistence.testing=jpa",
        "spring.datasource.url=jdbc:h2:mem:q1p6;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop",
})
@AutoConfigureMockMvc
class CrossControllerPersistenceIT {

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

    @Test
    @DisplayName("Q1-P6：跨控制器数据互通——建用例后提交评审成功（同库落盘即通）")
    void crossControllerDataFlows() throws Exception {
        String token = zhang();
        // 1. CaseController 建用例（落到 H2 库）
        mvc.perform(post("/api/v1/testing/cases")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CASE-Q6\",\"title\":\"互通示范\",\"module\":\"M01\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isCreated());
        // 2. CaseReviewController 提交评审（读同一 H2 库——内存模式必失败：种子里没有）
        mvc.perform(post("/api/v1/testing/cases/CASE-Q6/review-submission")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("评审中"));
    }
}
