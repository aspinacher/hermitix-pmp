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
class DeliveryControllerTest {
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
    @DisplayName("正反闭环（FR-M02＋送达个人域）：查看送达计数需 delivery:read；投递需 delivery:write")
    void permissionEnforced() throws Exception {
        // 前置：用 auth()（持写权限）投递送达，保证查询对象存在（测试序独立）
        mvc.perform(post("/api/v1/mgmt/delivery")
                        .header("Authorization", auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"D-PERM\",\"eventRef\":\"EVT-PERM\",\"recipientId\":\"SH-PERM\",\"channel\":\"email\"}"))
                .andExpect(status().is2xxSuccessful());

        // 正例：有 delivery:read → 查看送达计数放行 200
        mvc.perform(get("/api/v1/mgmt/delivery/counts?recipient=SH-PERM").header("Authorization", auth()))
                .andExpect(status().isOk());

        // 反例核心①：无 delivery:read → 查看送达计数 403
        mvc.perform(get("/api/v1/mgmt/delivery/counts?recipient=SH-PERM")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无 delivery:write → 投递 403（body required=false，反例不带 body）
        mvc.perform(post("/api/v1/mgmt/delivery")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }


    @Test
    @DisplayName("正反闭环：投递→未订阅拒→重投幂等→已读→计数恒等式（read+unread=total）")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + token();
        mvc.perform(post("/api/v1/mgmt/delivery").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"D-T\",\"eventRef\":\"EVT-001\",\"recipientId\":\"SH-1\",\"channel\":\"email\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("SENT"));
        // 未订阅拒
        mvc.perform(post("/api/v1/mgmt/delivery").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"D-U\",\"eventRef\":\"OTHER-001\",\"recipientId\":\"SH-1\",\"channel\":\"email\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("接收人未订阅该事件类型，拒绝投递"));
        // 重投幂等
        mvc.perform(post("/api/v1/mgmt/delivery").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"D-T\",\"eventRef\":\"EVT-001\",\"recipientId\":\"SH-1\",\"channel\":\"email\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("SENT"));
        // 已读
        mvc.perform(post("/api/v1/mgmt/delivery/D-T/read").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("READ"));
        // 计数恒等式
        mvc.perform(get("/api/v1/mgmt/delivery/counts?recipient=SH-1").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.read").value(1))
                .andExpect(jsonPath("$.unread").value(0));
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
    @DisplayName("反例：无会话一律 401（禁匿名读计数）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/mgmt/delivery/counts?recipient=SH-1"))
                .andExpect(status().isUnauthorized());
    }
}
