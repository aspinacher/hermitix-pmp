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
class OpsControllerTest {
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
    @DisplayName("正反闭环（FR-M02 接口侧＋FR-M17 操作留痕）：查看事件需 ops:read；维护规则/资源池/事件需 ops:write")
    void permissionEnforced() throws Exception {
        // 正例：有 ops:read → 事件列表放行 200
        mvc.perform(get("/api/v1/mgmt/ops/incidents").header("Authorization", auth()))
                .andExpect(status().isOk());

        // 反例核心①：无 ops:read → 查看事件 403
        mvc.perform(get("/api/v1/mgmt/ops/incidents")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无 ops:write → 定义资源池 403（带最小 body）
        mvc.perform(post("/api/v1/mgmt/ops/pools")
                        .header("Authorization", wangwu())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }


    @Test
    @DisplayName("正反闭环：规则冲突拒→资源池动作留痕→事件创建→分派→升级→降级拒")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + token();
        // 规则冲突拒
        mvc.perform(post("/api/v1/mgmt/ops/rules").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"R-T\",\"condition\":\"cpu>90%\",\"priority\":1,\"action\":\"重启\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/mgmt/ops/rules").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"R-T2\",\"condition\":\"cpu>90%\",\"priority\":1,\"action\":\"扩容\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("同优先级同条件诊断规则冲突，禁止覆盖"));
        // 资源池＋动作
        mvc.perform(post("/api/v1/mgmt/ops/pools").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"poolName\":\"app\",\"resourceCodes\":[\"SRV-1\"]}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/mgmt/ops/actions").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"poolName\":\"app\",\"resourceCode\":\"SRV-1\",\"action\":\"重启\"}"))
                .andExpect(status().isCreated());
        // 事件创建→分派→升级
        mvc.perform(post("/api/v1/mgmt/ops/incidents").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"INC-T\",\"summary\":\"CPU 打满\",\"level\":\"P3\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/mgmt/ops/incidents/dispatch").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"INC-T\",\"assignee\":\"lisi\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("DISPATCHED"));
        mvc.perform(post("/api/v1/mgmt/ops/incidents/escalate").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"INC-T\",\"level\":\"P1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.level").value("P1"));
        // 降级拒
        mvc.perform(post("/api/v1/mgmt/ops/incidents/escalate").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"INC-T\",\"level\":\"P3\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("事件等级只升不降"));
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
    @DisplayName("反例：无会话一律 401（禁匿名读事件）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/mgmt/ops/incidents"))
                .andExpect(status().isUnauthorized());
    }
}
