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
class StubControllerTest {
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
    @DisplayName("正反闭环（FR-M02＋FR-M16 挡板联调）：查看匹配规则需 stub:read；注册与运行态需 stub:write")
    void permissionEnforced() throws Exception {
        // 前置：用 auth()（持写权限）注册挡板，保证查询对象存在（测试序独立）
        mvc.perform(post("/api/v1/release/stubs")
                        .header("Authorization", auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"STUB-PERM\",\"name\":\"s1\"}"))
                .andExpect(status().is2xxSuccessful());

        // 正例：有 stub:read → 查看匹配规则放行 200
        mvc.perform(get("/api/v1/release/stubs/STUB-PERM/rules").header("Authorization", auth()))
                .andExpect(status().isOk());

        // 反例核心①：无 stub:read → 查看匹配规则 403
        mvc.perform(get("/api/v1/release/stubs/STUB-PERM/rules")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无 stub:write → 注册挡板 403（body required=false，反例不带 body）
        mvc.perform(post("/api/v1/release/stubs")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }


    @Test
    @DisplayName("正反闭环：登记→重复登记拒→启动→重复启动拒→热加载（不合格整批拒原配置保留）→合格加载")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + token();
        mvc.perform(post("/api/v1/release/stubs").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"STUB-T\",\"name\":\"支付挡板\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("OFFLINE"));
        // 重复登记拒
        mvc.perform(post("/api/v1/release/stubs").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"STUB-T\",\"name\":\"重复\"}"))
                .andExpect(status().isConflict());
        // 启动＋重复启动拒
        mvc.perform(post("/api/v1/release/stubs/STUB-T/startup").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("RUNNING"));
        mvc.perform(post("/api/v1/release/stubs/STUB-T/startup").header("Authorization", h))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("挡板已在运行，禁止重复启动"));
        // 热加载不合格整批拒（原配置保留）
        mvc.perform(post("/api/v1/release/stubs/STUB-T/rules").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"id\":\"R-1\",\"txType\":\"PAY\",\"matchCondition\":\"amount>0\",\"responseTemplate\":\"OK\"}]"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.loaded").value(1));
        mvc.perform(post("/api/v1/release/stubs/STUB-T/rules").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"id\":\"R-2\",\"txType\":\"REFUND\",\"matchCondition\":\"a\",\"responseTemplate\":\"OK\"},{\"id\":\"R-3\",\"txType\":\"Q\",\"matchCondition\":\"\",\"responseTemplate\":\"\"}]"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("原配置保留")));
        // 原配置保留（R-1 仍在）
        mvc.perform(get("/api/v1/release/stubs/STUB-T/rules").header("Authorization", h))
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
    @DisplayName("反例：无会话一律 401（禁匿名启挡板）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(post("/api/v1/release/stubs/STUB-T/startup"))
                .andExpect(status().isUnauthorized());
    }
}
