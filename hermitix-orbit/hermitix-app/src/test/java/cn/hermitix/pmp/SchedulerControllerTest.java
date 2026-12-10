package cn.hermitix.pmp;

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
class SchedulerControllerTest {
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
    @DisplayName("正反闭环（FR-M02＋执行平面调度）：节点注册等执行平面写入统一需 scheduler:write")
    void permissionEnforced() throws Exception {
        // 正例：有 scheduler:write → 节点注册放行 2xx（body required=false，给最小合法 body）
        mvc.perform(post("/api/v1/testing/scheduler/nodes")
                        .header("Authorization", auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nodeId\":\"ND-PERM\",\"address\":\"10.0.0.9:8080\"}"))
                .andExpect(status().is2xxSuccessful());

        // 反例核心①：无 scheduler:write → 节点注册 403（body required=false，反例不带 body）
        mvc.perform(post("/api/v1/testing/scheduler/nodes")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无 scheduler:write → 认领任务 403（@RequestBody 必需，带最小合法 body）
        mvc.perform(post("/api/v1/testing/scheduler/claims")
                        .header("Authorization", wangwu())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nodeId\":\"ND-1\",\"taskId\":\"T-1\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }


    @Test
    @DisplayName("正反闭环：注册→未心跳拒接→心跳续租→领取→重复领拒→乱序回执不覆盖→位点闸门")
    void fullLifecycle() throws Exception {
        String h = auth();
        mvc.perform(post("/api/v1/testing/scheduler/nodes").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nodeId\":\"NODE-T\",\"address\":\"10.0.0.9\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ready").value(false));
        // 未心跳拒接
        mvc.perform(post("/api/v1/testing/scheduler/claims").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nodeId\":\"NODE-T\",\"taskId\":\"TASK-1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("节点未就绪（未心跳或租约到期），拒绝接任务"));
        // 心跳续租
        mvc.perform(post("/api/v1/testing/scheduler/nodes/NODE-T/heartbeat").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ready").value(true));
        // 领取
        mvc.perform(post("/api/v1/testing/scheduler/claims").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nodeId\":\"NODE-T\",\"taskId\":\"TASK-1\"}"))
                .andExpect(status().isCreated());
        // 乱序回执不覆盖
        mvc.perform(post("/api/v1/testing/scheduler/reports").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"taskId\":\"TASK-1\",\"nodeId\":\"NODE-T\",\"seq\":1,\"state\":\"RUNNING\",\"detail\":\"50%\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/testing/scheduler/reports").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"taskId\":\"TASK-1\",\"nodeId\":\"NODE-T\",\"seq\":0,\"state\":\"QUEUED\",\"detail\":\"0%\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.seq").value(1));
        // 位点闸门
        mvc.perform(post("/api/v1/testing/scheduler/offsets?taskId=TASK-1&offset=10").header("Authorization", h))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("样本未落库，禁止提交位点"));
        mvc.perform(post("/api/v1/testing/scheduler/samples?taskId=TASK-1").header("Authorization", h))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/testing/scheduler/offsets?taskId=TASK-1&offset=10").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.offset").value(10));
    }

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名领任务）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(post("/api/v1/testing/scheduler/claims")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nodeId\":\"X\",\"taskId\":\"TASK-1\"}"))
                .andExpect(status().isUnauthorized());
    }
}
