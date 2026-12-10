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

    @Autowired
    private OpenIntegrationController openController;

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
    private String wangwu() throws Exception {
        long counter = Instant.now().getEpochSecond() / 30;
        String secret = java.util.Base64.getEncoder().encodeToString("0123456789abcdef0123".getBytes());
        String code = new cn.hermitix.pmp.auth.TotpVerifier().codeAt(secret, counter);
        MvcResult result = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wangwu\",\"password\":\"Passw0rd-2026\",\"totp\":\"" + code + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return "Bearer " + result.getResponse().getContentAsString()
                .replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
    }

    @Test
    @DisplayName("正反闭环（FR-M02＋FR-M29 开放集成渠道）：查看密钥清单需 openintegration:read；签发需 openintegration:write")
    void permissionEnforced() throws Exception {
        // 正例：有 openintegration:read → 查看密钥清单放行 200
        mvc.perform(get("/api/v1/access/open/keys").header("Authorization", auth()))
                .andExpect(status().isOk());

        // 反例核心①：无 openintegration:read → 查看密钥清单 403
        mvc.perform(get("/api/v1/access/open/keys")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无 openintegration:write → 签发密钥 403（body required=false，反例不带 body）
        mvc.perform(post("/api/v1/access/open/keys")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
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
    @DisplayName("正反闭环：外部缺陷同步——HMAC 签名口径（错误拒→正确过→重放幂等）")
    void defectSyncHmac() throws Exception {
        String h = "Bearer " + token();
        String payload = "EXT-TH|注入";
        String goodSig = cn.hermitix.pmp.access.OpenIntegrationService.hmacSha256(payload, "hash-tds");
        // 签发 Key（secret=hash-tds）
        mvc.perform(post("/api/v1/access/open/keys").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"keyId\":\"KEY-TDS\",\"holder\":\"缺陷系统\",\"approved\":true,\"secretHash\":\"hash-tds\"}"))
                .andExpect(status().isCreated());
        // 错误签名拒
        mvc.perform(post("/api/v1/access/open/defect-sync").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalRef\":\"EXT-TH\",\"keyId\":\"KEY-TDS\",\"signature\":\"wrong\",\"title\":\"注入\",\"severity\":\"P1\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("签名校验失败，拒绝访问"));
        // 正确签名同步过
        mvc.perform(post("/api/v1/access/open/defect-sync").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalRef\":\"EXT-TH\",\"keyId\":\"KEY-TDS\",\"signature\":\"" + goodSig + "\",\"title\":\"注入\",\"severity\":\"P1\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.defectCode").value("DF-EXT-EXT-TH"));
        // 重放幂等
        mvc.perform(post("/api/v1/access/open/defect-sync").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalRef\":\"EXT-TH\",\"keyId\":\"KEY-TDS\",\"signature\":\"" + goodSig + "\",\"title\":\"注入\",\"severity\":\"P1\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.defectCode").value("DF-EXT-EXT-TH"));
    }

    @Test
    @DisplayName("正例：同步落库数据面——同步后内部缺陷反查（title/severity 元数据正确）")
    void defectSyncDataFlow() throws Exception {
        String h = "Bearer " + token();
        mvc.perform(post("/api/v1/access/open/keys").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"keyId\":\"KEY-DF\",\"holder\":\"外部\",\"approved\":true,\"secretHash\":\"hash-df\"}"))
                .andExpect(status().isCreated());
        String payload = "EXT-DF|数据面缺陷";  // HMAC payload=externalRef|title（与 service 口径一致）
        String sig = cn.hermitix.pmp.access.OpenIntegrationService.hmacSha256(payload, "hash-df");
        mvc.perform(post("/api/v1/access/open/defect-sync").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalRef\":\"EXT-DF\",\"keyId\":\"KEY-DF\",\"signature\":\"" + sig + "\",\"title\":\"数据面缺陷\",\"severity\":\"P2\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isCreated());
        // 数据面反查：内部缺陷已落库且元数据正确
        var defect = openController.defectRepository().find("DF-EXT-EXT-DF").orElseThrow();
        org.junit.jupiter.api.Assertions.assertEquals("数据面缺陷", defect.title());
        org.junit.jupiter.api.Assertions.assertEquals("P2", defect.severity());
        org.junit.jupiter.api.Assertions.assertEquals("EXT-DF", defect.sourceCase());  // 来源锚定
    }
}
