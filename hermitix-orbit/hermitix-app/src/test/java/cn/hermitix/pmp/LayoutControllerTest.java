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
class LayoutControllerTest {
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
    @DisplayName("正反闭环（FR-M02＋FR-M30 布局自定义）：查看布局需 layout:read；保存需 layout:write")
    void permissionEnforced() throws Exception {
        // 前置：用 auth()（持写权限）保存布局，保证查询对象存在（测试序独立）
        mvc.perform(post("/api/v1/access/layout")
                        .header("Authorization", auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"breakpoint\":\"perm\",\"layoutJson\":\"{}\"}"))
                .andExpect(status().is2xxSuccessful());

        // 正例：有 layout:read → 查看布局放行 200
        mvc.perform(get("/api/v1/access/layout/perm").header("Authorization", auth()))
                .andExpect(status().isOk());

        // 反例核心①：无 layout:read → 查看布局 403
        mvc.perform(get("/api/v1/access/layout/perm")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无 layout:write → 保存布局 403（body required=false，反例不带 body）
        mvc.perform(post("/api/v1/access/layout")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }


    @Test
    @DisplayName("正反闭环：保存→恢复一致→断点独立→损坏回落默认→重置默认")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + token();
        String desktop = "{\"version\":\"v1\",\"panels\":[{\"id\":\"home\",\"x\":2,\"y\":1,\"w\":4,\"h\":3}]}";
        // layoutJson 作为 JSON 字符串字段：内层引号写成 \\\" （JSON 载荷层转义）
        String payload = "{\"breakpoint\":\"desktop\",\"layoutJson\":\"{\\\"version\\\":\\\"v1\\\",\\\"panels\\\":[{\\\"id\\\":\\\"home\\\",\\\"x\\\":2,\\\"y\\\":1,\\\"w\\\":4,\\\"h\\\":3}]}\",\"broken\":false}";
        // 保存
        mvc.perform(post("/api/v1/access/layout").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated());
        // 恢复一致
        mvc.perform(get("/api/v1/access/layout/desktop").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.layout").value(org.hamcrest.Matchers.containsString("\"x\":2")));
        // 断点独立（mobile 未保存→默认）
        mvc.perform(get("/api/v1/access/layout/mobile").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.layout").value(org.hamcrest.Matchers.containsString("\"version\":\"v1\"")));
        // 损坏数据保存后 load 回落默认（禁白屏）
        mvc.perform(post("/api/v1/access/layout").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"breakpoint\":\"desktop\",\"layoutJson\":\"broken{\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/v1/access/layout/desktop").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.layout").value(org.hamcrest.Matchers.containsString("home")));
        // 重置默认
        mvc.perform(post("/api/v1/access/layout/desktop/reset").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reset").value(true));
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
    @DisplayName("反例：无会话一律 401（禁匿名读布局）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/access/layout/desktop"))
                .andExpect(status().isUnauthorized());
    }
}
