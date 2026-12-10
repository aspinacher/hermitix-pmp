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
class AutomationControllerTest {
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
    @DisplayName("正反闭环（FR-M02＋自动化专项）：查看脚本版本需 automation:read；维护脚本需 automation:write")
    void permissionEnforced() throws Exception {
        // 前置：用 auth()（持写权限）登记脚本，保证查询对象存在（测试序独立）
        mvc.perform(post("/api/v1/testing/automation/specs")
                        .header("Authorization", auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"AUT-PERM\",\"framework\":\"junit\",\"script\":\"s1\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().is2xxSuccessful());

        // 正例：有 automation:read → 查看脚本版本放行 200
        mvc.perform(get("/api/v1/testing/automation/specs/AUT-PERM/versions").header("Authorization", auth()))
                .andExpect(status().isOk());

        // 反例核心①：无 automation:read → 查看脚本版本 403
        mvc.perform(get("/api/v1/testing/automation/specs/AUT-PERM/versions")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无 automation:write → 登记脚本 403（body required=false，反例不带 body）
        mvc.perform(post("/api/v1/testing/automation/specs")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }


    @Test
    @DisplayName("正反闭环：规格登记（版本自增）→版本反查→执行锚定版本→flaky 隔离→转缺陷")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + token();
        mvc.perform(post("/api/v1/testing/automation/specs").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"AS-T\",\"framework\":\"junit\",\"script\":\"s1\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(1));
        // 版本反查
        mvc.perform(get("/api/v1/testing/automation/specs/AS-T/versions").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
        // 执行（锚定版本）
        mvc.perform(post("/api/v1/testing/automation/runs").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"AR-T\",\"specCode\":\"AS-T\",\"trigger\":\"MANUAL\",\"verdict\":\"PASSED\",\"retryPolicy\":\"retry=2\",\"attempt\":1}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.specVersion").value(1));
        // flaky 隔离（连续 3 次 FAILED）
        for (int i = 0; i < 3; i++) {
            mvc.perform(post("/api/v1/testing/automation/runs").header("Authorization", h)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"id\":\"AR-T\",\"specCode\":\"AS-T\",\"trigger\":\"MANUAL\",\"verdict\":\"FAILED\",\"retryPolicy\":\"retry=2\",\"attempt\":1}"))
                    .andExpect(status().isCreated());
        }
        mvc.perform(get("/api/v1/testing/automation/specs/AS-T/runs").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(4));
        // 转缺陷
        mvc.perform(post("/api/v1/testing/automation/to-defect").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"defectCode\":\"DF-AT\",\"specCode\":\"AS-T\",\"title\":\"自动化失败\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sourceCase").value("AS-T/v1"));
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
    @DisplayName("反例：无会话一律 401（禁匿名跑自动化）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(post("/api/v1/testing/automation/runs"))
                .andExpect(status().isUnauthorized());
    }
}
