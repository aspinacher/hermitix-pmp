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
class NotificationControllerTest {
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
    @DisplayName("正反闭环：发送（渠道来自干系人）→静音拒→已读回执→按人筛选")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + zhang();
        mvc.perform(post("/api/v1/mgmt/notifications").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"N-T\",\"eventRef\":\"EVT-001\",\"charterCode\":\"CH-01\",\"recipientId\":\"SH-1\",\"content\":\"需求基线已建立\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.channel").value("email"));
        mvc.perform(post("/api/v1/mgmt/notifications").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"N-M\",\"eventRef\":\"EVT-001\",\"charterCode\":\"CH-01\",\"recipientId\":\"SH-M\",\"content\":\"x\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("接收人已静音，禁止发送（静音≠移除）"));
        mvc.perform(post("/api/v1/mgmt/notifications/N-T/read").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.read").value(true));
        mvc.perform(get("/api/v1/mgmt/notifications?recipient=SH-1").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
    }

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名读通知）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/mgmt/notifications"))
                .andExpect(status().isUnauthorized());
    }
}
