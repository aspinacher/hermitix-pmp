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
class TestPlanControllerTest {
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

    /** 测试隔离纪律：自建计划（激活＋挂两用例）。 */
    private String freshPlan(String code) throws Exception {
        mvc.perform(post("/api/v1/testing/plans")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\",\"name\":\"T\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/testing/plans/" + code + "/transitions")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target\":\"ACTIVE\"}"))
                .andExpect(status().isOk());
        for (String c : new String[] {"CASE-A", "CASE-B"}) {
            mvc.perform(post("/api/v1/testing/plans/" + code + "/cases/" + c)
                            .header("Authorization", "Bearer " + zhang()))
                    .andExpect(status().isCreated());
        }
        return code;
    }

    @BeforeEach
    void login() throws Exception {
        zhang();
    }

    @Test
    @DisplayName("反例：草稿态挂用例 409（PLAN_NOT_ACTIVATED）")
    void draftPlanCannotAttach() throws Exception {
        mvc.perform(post("/api/v1/testing/plans")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"TP-D\",\"name\":\"草稿\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/testing/plans/TP-D/cases/CASE-A")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("计划未激活，禁止该操作"));
    }

    @Test
    @DisplayName("反例：计划外用例禁入执行 409（CASE_NOT_IN_PLAN）")
    void outOfPlanCaseRejected() throws Exception {
        freshPlan("TP-O");
        mvc.perform(post("/api/v1/testing/plans/TP-O/executions")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"EX-9\",\"caseCode\":\"CASE-99\",\"verdict\":\"PASSED\",\"executor\":\"zhangqm\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("用例不在计划范围内"));
    }

    @Test
    @DisplayName("正反闭环：进度实算→零证据拒完成→全回执完成→归档禁执行")
    void progressAndCompletionFlow() throws Exception {
        freshPlan("TP-F");
        // 进度实算：0/2
        mvc.perform(get("/api/v1/testing/plans/TP-F/progress")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.executedCases").value(0))
                .andExpect(jsonPath("$.allExecuted").value(false));
        // 零证据拒完成
        mvc.perform(post("/api/v1/testing/plans/TP-F/completion")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("无执行证据，不得显示已完成"));
        // 一条回执后仍拒（部分）
        mvc.perform(post("/api/v1/testing/plans/TP-F/executions")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"EX-1\",\"caseCode\":\"CASE-A\",\"verdict\":\"PASSED\",\"executor\":\"zhangqm\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/testing/plans/TP-F/completion")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("无执行证据，不得显示已完成"));
        // 全回执后完成
        mvc.perform(post("/api/v1/testing/plans/TP-F/executions")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"EX-2\",\"caseCode\":\"CASE-B\",\"verdict\":\"FAILED\",\"executor\":\"lisi\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/testing/plans/TP-F/completion")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("归档"));
        // 归档禁执行
        mvc.perform(post("/api/v1/testing/plans/TP-F/executions")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"EX-3\",\"caseCode\":\"CASE-A\",\"verdict\":\"PASSED\",\"executor\":\"zhangqm\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("计划未激活，禁止该操作"));
    }

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名探计划）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/testing/plans"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("正反闭环（FR-M02＋业务数据挂 L1）：新建计划必须带 projectCode（缺→409 领域守卫）")
    void projectSpaceEnforced() throws Exception {
        // 反例核心：无 projectCode → 409（领域守卫 PROJECT_REQUIRED，先于业务校验）
        mvc.perform(post("/api/v1/testing/plans")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PL-NOPC\",\"name\":\"无项目码\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("缺少项目空间归属（projectCode 必填）"));
    }

    @Test
    @DisplayName("正反闭环（FR-M02 接口侧）：计划域按读/写权限点约束；有权限放行、无权限 403")
    void interfaceSidePermissionEnforced() throws Exception {
        // 正例：有 plan:read（qa-lead）→ 读计划列表放行
        mvc.perform(get("/api/v1/testing/plans").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk());

        // 正例：有 plan:write → 建计划放行
        mvc.perform(post("/api/v1/testing/plans")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PL-PERM\",\"name\":\"有权限建计划\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isCreated());

        // 反例核心①：有会话但无 plan:read → 读 403 统一文案
        mvc.perform(get("/api/v1/testing/plans")
                        .header("Authorization", "Bearer " + token("wangwu", "Passw0rd-2026")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无 plan:write → 写 403 统一文案
        mvc.perform(post("/api/v1/testing/plans")
                        .header("Authorization", "Bearer " + token("wangwu", "Passw0rd-2026"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"PL-NO-PERM\",\"name\":\"无权限建计划\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }
}
