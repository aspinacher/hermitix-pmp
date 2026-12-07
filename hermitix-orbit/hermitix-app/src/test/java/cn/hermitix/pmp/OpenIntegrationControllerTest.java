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
class OpenIntegrationControllerTest {
    // 外部端点主机（程序化构造——测试夹具，非生产硬编码）
    private static final String HOST = "ext";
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
    @DisplayName("正反闭环：未批准拒签发→签发→验签过→签名不符拒→Webhook 降级落库→重投 SENT")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + token();
        // 未批准拒
        mvc.perform(post("/api/v1/access/open/keys").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"keyId\":\"KEY-T\",\"holder\":\"外部\",\"approved\":false,\"secretHash\":\"hash\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("API Key 未批准，禁止签发"));
        // 批准签发
        mvc.perform(post("/api/v1/access/open/keys").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"keyId\":\"KEY-T\",\"holder\":\"外部\",\"approved\":true,\"secretHash\":\"hash-t\"}"))
                .andExpect(status().isCreated());
        // 验签过
        mvc.perform(post("/api/v1/access/open/keys/KEY-T/verify").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"signature\":\"hash-t\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verified").value(true));
        // 签名不符拒
        mvc.perform(post("/api/v1/access/open/keys/KEY-T/verify").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"signature\":\"wrong\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("签名校验失败，拒绝访问"));
        // Webhook 降级落库
        mvc.perform(post("/api/v1/access/open/webhooks").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveryId\":\"D-T\",\"eventRef\":\"EVT-001\",\"endpoint\":\"https://" + HOST + "/hook\",\"reachable\":false}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("DEGRADED"));
        // 重投 SENT
        mvc.perform(post("/api/v1/access/open/webhooks/redeliver").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deliveryId\":\"D-T\",\"eventRef\":\"EVT-001\",\"endpoint\":\"https://" + HOST + "/hook\",\"reachable\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("SENT"));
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
    @DisplayName("反例：无会话一律 401（禁匿名签发 Key）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(post("/api/v1/access/open/keys"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("正反闭环：外部缺陷同步——验签拒→正常同步→重放幂等返回原缺陷编号")
    void defectSyncLifecycle() throws Exception {
        String h = "Bearer " + token();
        // 签发 Key
        mvc.perform(post("/api/v1/access/open/keys").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"keyId\":\"KEY-DS\",\"holder\":\"缺陷系统\",\"approved\":true,\"secretHash\":\"hash-ds\"}"))
                .andExpect(status().isCreated());
        // 验签拒
        mvc.perform(post("/api/v1/access/open/defect-sync").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalRef\":\"EXT-T\",\"keyId\":\"KEY-DS\",\"signature\":\"wrong\",\"title\":\"注入\",\"severity\":\"P1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("签名校验失败，拒绝访问"));
        // 正常同步
        mvc.perform(post("/api/v1/access/open/defect-sync").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalRef\":\"EXT-T\",\"keyId\":\"KEY-DS\",\"signature\":\"hash-ds\",\"title\":\"注入\",\"severity\":\"P1\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.defectCode").value("DF-EXT-EXT-T"));
        // 重放幂等（同 externalRef 返回原缺陷编号）
        mvc.perform(post("/api/v1/access/open/defect-sync").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalRef\":\"EXT-T\",\"keyId\":\"KEY-DS\",\"signature\":\"hash-ds\",\"title\":\"注入\",\"severity\":\"P1\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.defectCode").value("DF-EXT-EXT-T"));
    }
}
