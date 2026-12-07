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
class RiskControllerTest {
    @Autowired
    private MockMvc mvc;

    private String auth() throws Exception {
        long counter = Instant.now().getEpochSecond() / 30;
        String secret = java.util.Base64.getEncoder().encodeToString("0123456789abcdef0123".getBytes());
        String code = new cn.hermitix.pmp.auth.TotpVerifier().codeAt(secret, counter);
        MvcResult result = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"zhangqm\",\"password\":\"Passw0rd-2026\",\"totp\":\"" + code + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return "Bearer " + result.getResponse().getContentAsString()
                .replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
    }

    @Test
    @DisplayName("正反闭环：登记→未评估升级拒→评估→升级联动→归档未审批拒")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + token();
        mvc.perform(post("/api/v1/mgmt/risks").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"RK-T\",\"title\":\"延期风险\",\"level\":\"P2\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("REGISTERED"));
        // 未评估升级拒
        mvc.perform(post("/api/v1/mgmt/risks/RK-T/escalation").header("Authorization", h))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("风险未评估，禁止升级值班"));
        // 评估
        mvc.perform(post("/api/v1/mgmt/risks/RK-T/evaluation").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"level\":\"P1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("EVALUATED"));
        // 升级联动值班
        mvc.perform(post("/api/v1/mgmt/risks/RK-T/escalation").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.incidentCode").value("RK-T"));
        // 归档未审批拒
        mvc.perform(post("/api/v1/mgmt/risks/baseline-archives").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"baselineCode\":\"BL-T\",\"changeId\":\"CR-NO\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("未审批变更禁归档"));
    }

    private String token() throws Exception {
        long counter = Instant.now().getEpochSecond() / 30;
        String secret = java.util.Base64.getEncoder().encodeToString("0123456789abcdef0123".getBytes());
        String code = new cn.hermitix.pmp.auth.TotpVerifier().codeAt(secret, counter);
        MvcResult result = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"zhangqm\",\"password\":\"Passw0rd-2026\",\"totp\":\"" + code + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return result.getResponse().getContentAsString()
                .replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
    }

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名读风险）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/mgmt/risks"))
                .andExpect(status().isUnauthorized());
    }
}
