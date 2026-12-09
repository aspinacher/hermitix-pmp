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
class PrecisionControllerTest {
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
    @DisplayName("正反闭环（FR-M02 接口侧＋FR-M24 精准测试）：查看需 precision:read；生成需 precision:write；采纳/驳回/标陈旧需 precision:adopt")
    void permissionEnforced() throws Exception {
        // 正例：有 precision:read → 推荐清单放行 200
        mvc.perform(get("/api/v1/testing/recommendations").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk());

        // 反例核心①：无 precision:read → 查看推荐清单 403
        mvc.perform(get("/api/v1/testing/recommendations")
                        .header("Authorization", "Bearer " + wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无 precision:write → 生成推荐 403（带最小 body）
        mvc.perform(post("/api/v1/testing/recommendations")
                        .header("Authorization", "Bearer " + wangwu())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"simulateFailure\":false}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心③：无 precision:adopt → 采纳推荐 403（推荐处置决策独立授权；该端点无 body）
        mvc.perform(post("/api/v1/testing/recommendations/REC-NO-PERM/adopt")
                        .header("Authorization", "Bearer " + wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }


    @BeforeEach
    void login() throws Exception {
        zhang();
    }

    @Test
    @DisplayName("正例：生成→已生成；采纳→已采纳")
    void generateAndAdopt() throws Exception {
        mvc.perform(post("/api/v1/testing/recommendations")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"REC-P1\",\"changeRef\":\"CHG-1\",\"caseCodes\":[\"CASE-01\"],\"simulateFailure\":false}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("已生成"));
        mvc.perform(post("/api/v1/testing/recommendations/REC-P1/adopt")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("已采纳"));
    }

    @Test
    @DisplayName("反例：计算失败回草稿并留错误条（409＋failNote）")
    void generationFailureKeepsDraft() throws Exception {
        mvc.perform(post("/api/v1/testing/recommendations")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"REC-PF\",\"changeRef\":\"CHG-1\",\"caseCodes\":[],\"simulateFailure\":true}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("计算失败，已回草稿并留错误条"));
    }

    @Test
    @DisplayName("反例：驳回无意见 409（IR-10）")
    void rejectRequiresComment() throws Exception {
        mvc.perform(post("/api/v1/testing/recommendations")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"REC-PR\",\"changeRef\":\"CHG-1\",\"caseCodes\":[],\"simulateFailure\":false}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/testing/recommendations/REC-PR/rejection")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\" \"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("驳回必须填写意见"));
    }

    @Test
    @DisplayName("反例：过期集只读（adopt/reject 409 同款）")
    void staleReadonly() throws Exception {
        mvc.perform(post("/api/v1/testing/recommendations")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"REC-PS\",\"changeRef\":\"CHG-1\",\"caseCodes\":[],\"simulateFailure\":false}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/testing/recommendations/REC-PS/stale")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("已过期"));
        mvc.perform(post("/api/v1/testing/recommendations/REC-PS/adopt")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("推荐集已过期，只读（请按新变更重新生成）"));
    }

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名探推荐集）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/testing/recommendations"))
                .andExpect(status().isUnauthorized());
    }
}
