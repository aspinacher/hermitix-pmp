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
class PerformanceControllerTest {
    @Autowired
    private MockMvc mvc;

    private String token(String username, String password) throws Exception {
        long counter = Instant.now().getEpochSecond() / 30;
        String secret = java.util.Base64.getEncoder().encodeToString("0123456789abcdef0123".getBytes());
        String code = new cn.hermitix.pmp.auth.TotpVerifier().codeAt(secret, counter);
        MvcResult result = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password
                                + "\",\"totp\":\"" + code + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return result.getResponse().getContentAsString().replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
    }

    private String zhang() throws Exception {
        return token("zhangqm", "Passw0rd-2026");
    }
    private String wangwu() throws Exception {
        return token("wangwu", "Passw0rd-2026");
    }

    @Test
    @DisplayName("正反闭环（FR-M02 接口侧＋性能演练留痕）：查看演练记录需 performance:read；维护脚本需 performance:write")
    void permissionEnforced() throws Exception {
        // 正例：有读取权限 → 正反闭环（FR-M02 接口侧＋性能演练留痕）放行 200
        mvc.perform(get("/api/v1/testing/perf/scenarios/SCN-1/runs").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk());

        // 反例核心①：无读取权限 → 查看演练记录 403
        mvc.perform(get("/api/v1/testing/perf/scenarios/SCN-1/runs")
                        .header("Authorization", "Bearer " + wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无写入权限 → 登记脚本 403（带最小 body）
        mvc.perform(post("/api/v1/testing/perf/scripts")
                        .header("Authorization", "Bearer " + wangwu())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"valid\":false}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }


    @BeforeEach
    void login() throws Exception {
        zhang();
    }

    @Test
    @DisplayName("反例：校验失败脚本 409 且不生效（SCRIPT_VALIDATION_FAILED）")
    void invalidScriptRejected() throws Exception {
        mvc.perform(post("/api/v1/testing/perf/scripts")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PS-BAD\",\"name\":\"坏\",\"dsl\":\"x\",\"valid\":false}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("DSL 校验失败，脚本未生效"));
    }

    @Test
    @DisplayName("正反闭环：可重复触发（两次 run 两条记录）＋监控锚定＋报告锚定")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + zhang();
        mvc.perform(post("/api/v1/testing/perf/scripts").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PS-T\",\"name\":\"压测\",\"dsl\":\"t\",\"valid\":true}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/testing/perf/scenarios").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"SC-T\",\"name\":\"场景\",\"scriptCode\":\"PS-T\",\"threadCount\":10,\"durationSeconds\":60}"))
                .andExpect(status().isCreated());
        // 可重复触发
        mvc.perform(post("/api/v1/testing/perf/scenarios/SC-T/runs").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"trigger\":\"manual\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/testing/perf/scenarios/SC-T/runs").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"trigger\":\"schedule\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/v1/testing/perf/scenarios/SC-T/runs").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        // 监控锚定
        mvc.perform(post("/api/v1/testing/perf/runs/monitors").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"MS-T\",\"runId\":\"SC-T/run-1\",\"tps\":100,\"avgResponseMs\":50,\"errorCount\":0}"))
                .andExpect(status().isCreated());
        // 报告锚定真实执行
        mvc.perform(post("/api/v1/testing/perf/reports").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"RPT-T\",\"runId\":\"SC-T/run-1\",\"summary\":\"TPS 100\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.runId").isNotEmpty());
    }

    @Test
    @DisplayName("反例：报告无执行记录 409（REPORT_WITHOUT_EXECUTION）")
    void reportWithoutExecutionRejected() throws Exception {
        mvc.perform(post("/api/v1/testing/perf/reports")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"RPT-X\",\"runId\":\"SC-NO/run-99\",\"summary\":\"凭空\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("报告锚定的执行不存在，禁凭空生成"));
    }

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名触发压测）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(post("/api/v1/testing/perf/scenarios/SC-1/runs"))
                .andExpect(status().isUnauthorized());
    }
}
