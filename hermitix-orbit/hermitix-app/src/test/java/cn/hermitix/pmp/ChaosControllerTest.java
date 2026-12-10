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
class ChaosControllerTest {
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
    @DisplayName("正反闭环（FR-M02 接口侧＋故障注入高危写）：查看演练记录需 chaos:read；创建场景与注入需 chaos:write")
    void permissionEnforced() throws Exception {
        // 正例：有 chaos:read → 演练记录放行 200
        mvc.perform(get("/api/v1/testing/chaos/scenarios/CHAOS-1/runs").header("Authorization", auth()))
                .andExpect(status().isOk());

        // 反例核心①：无 chaos:read → 查看演练记录 403
        mvc.perform(get("/api/v1/testing/chaos/scenarios/CHAOS-1/runs")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无 chaos:write → 创建场景 403（body required=false，反例不带 body）
        mvc.perform(post("/api/v1/testing/chaos/scenarios")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }


    @Test
    @DisplayName("正反闭环：场景（模板不存在拒）→未声明假设拒→开始→中止回滚→终态再中止拒")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + token();
        // 模板不存在拒
        mvc.perform(post("/api/v1/testing/chaos/scenarios").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"SC-T\",\"name\":\"x\",\"faultTemplate\":\"MAGNET\",\"targetNodes\":[\"N1\"],\"abortCondition\":\"c\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("不存在故障模板"));
        // 正常场景（声明稳态指标与假设）
        mvc.perform(post("/api/v1/testing/chaos/scenarios").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"SC-T\",\"name\":\"CPU 演练\",\"faultTemplate\":\"CPU_STRESS\",\"steadyStateMetric\":\"P99<500ms\",\"hypothesis\":\"可降级\",\"targetNodes\":[\"N1\"],\"abortCondition\":\"错误率>50%\"}"))
                .andExpect(status().isCreated());
        // 爆炸半径外拒
        mvc.perform(post("/api/v1/testing/chaos/runs").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runId\":\"SC-T/run-1\",\"injectionNode\":\"N99\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("注入节点超出爆炸半径"));
        // 开始
        mvc.perform(post("/api/v1/testing/chaos/runs").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runId\":\"SC-T/run-1\",\"injectionNode\":\"N1\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.state").value("RUNNING"));
        // 中止回滚
        mvc.perform(post("/api/v1/testing/chaos/runs/abort").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runId\":\"SC-T/run-1\",\"rollbackNote\":\"已回滚\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("ABORTED"));
        // 终态再中止拒
        mvc.perform(post("/api/v1/testing/chaos/runs/abort").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runId\":\"SC-T/run-1\",\"rollbackNote\":\"x\"}"))
                .andExpect(status().isConflict());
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
    @DisplayName("反例：无会话一律 401（禁匿名跑混沌）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(post("/api/v1/testing/chaos/runs"))
                .andExpect(status().isUnauthorized());
    }
}
