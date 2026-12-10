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
class SecurityTestControllerTest {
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
    @DisplayName("正反闭环（FR-M02 接口侧＋安全证据留痕）：查看用例版本需 security:read；维护用例需 security:write")
    void permissionEnforced() throws Exception {
        // 正例：有读取权限 → 正反闭环（FR-M02 接口侧＋安全证据留痕）放行 200
        // 前置：用 auth()（持写权限）登记用例，保证查询对象存在（测试序独立）
        mvc.perform(post("/api/v1/testing/security")
                        .header("Authorization", auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"SEC-PERM\",\"carrier\":\"API\",\"script\":\"s1\"}"))
                .andExpect(status().is2xxSuccessful());

        // 正例：有读取权限 → 查看用例版本放行 200
        mvc.perform(get("/api/v1/testing/security/SEC-PERM/versions").header("Authorization", auth()))
                .andExpect(status().isOk());

        // 反例核心①：无读取权限 → 查看用例版本 403
        mvc.perform(get("/api/v1/testing/security/SEC-PERM/versions")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无写入权限 → 保存用例 403（带最小 body）
        mvc.perform(post("/api/v1/testing/security")
                        .header("Authorization", wangwu())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }


    @Test
    @DisplayName("正反闭环：登记（版本自增）→版本反查→执行锚定版本→孤立证据拒→锚定后反查")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + token();
        mvc.perform(post("/api/v1/testing/security").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"SEC-T\",\"carrier\":\"API\",\"script\":\"s1\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(1));
        mvc.perform(get("/api/v1/testing/security/SEC-T/versions").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
        mvc.perform(post("/api/v1/testing/security/SEC-T/runs").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"SR-T\",\"carrier\":\"API\",\"verdict\":\"FAILED\",\"finding\":\"越权\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.caseVersion").value(1));
        // 孤立证据拒
        mvc.perform(post("/api/v1/testing/security/runs/SR-NO/evidences").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"SE-NO\",\"fileName\":\"x.pdf\",\"contentRef\":\"r\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("执行记录不存在，证据禁孤立"));
        // 锚定后反查
        mvc.perform(post("/api/v1/testing/security/runs/SR-T/evidences").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"SE-T\",\"fileName\":\"证据.pdf\",\"contentRef\":\"r\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/v1/testing/security/runs/SR-T/evidences").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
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
    @DisplayName("反例：无会话一律 401（禁匿名跑安全测试）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(post("/api/v1/testing/security/SEC-T/runs"))
                .andExpect(status().isUnauthorized());
    }
}
