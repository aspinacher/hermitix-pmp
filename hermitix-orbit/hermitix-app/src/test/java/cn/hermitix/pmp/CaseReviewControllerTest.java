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
class CaseReviewControllerTest {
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
    @DisplayName("正反闭环（FR-M02＋FR-M10 版本与评审）：查看评审状态需 casereview:read；提交需 casereview:write；通过需 casereview:decide")
    void permissionEnforced() throws Exception {
        // 正例：有 casereview:read → 查看种子评审状态放行 200（CASE-01 种子 IN_REVIEW）
        mvc.perform(get("/api/v1/testing/cases/CASE-01/review").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk());

        // 反例核心①：无 casereview:read → 查看评审状态 403
        mvc.perform(get("/api/v1/testing/cases/CASE-01/review")
                        .header("Authorization", "Bearer " + wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无 casereview:decide → 评审通过 403（关键决策独立授权；端点无 body）
        mvc.perform(post("/api/v1/testing/cases/CASE-02/review-pass")
                        .header("Authorization", "Bearer " + wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }


    @BeforeEach
    void login() throws Exception {
        zhang();
    }

    @Test
    @DisplayName("正例：CASE-01 已在评审中→通过合法（IN_REVIEW→PASSED）")
    void passFromInReview() throws Exception {
        mvc.perform(post("/api/v1/testing/cases/CASE-01/review-pass")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("已通过"));
    }

    @Test
    @DisplayName("反例：非法跃迁 409（CASE-02 未提交→直通过拒）")
    void passFromDraftRejected() throws Exception {
        mvc.perform(post("/api/v1/testing/cases/CASE-02/review-pass")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("评审状态流转不被允许"));
    }

    @Test
    @DisplayName("反例：驳回无意见 409（必填意见）")
    void rejectRequiresComment() throws Exception {
        // 隔离纪律：自建用例（CASE-01 可能被别的用例推到终态）
        mvc.perform(post("/api/v1/testing/cases/CASE-02/review-submission")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/testing/cases/CASE-02/review-rejection")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("驳回必须填写意见"));
        mvc.perform(post("/api/v1/testing/cases/CASE-02/review-rejection")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"comment\":\"缺负面用例\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("已驳回"));
    }

    @Test
    @DisplayName("反例：批量导入原子性——失败行整批拒＋failures 报告（禁部分导入）")
    void importAtomicWithReport() throws Exception {
        mvc.perform(post("/api/v1/testing/case-imports")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"code\":\"CASE-A\",\"title\":\"A\",\"module\":\"M01\",\"projectCode\":\"PRJ-AP\"},"
                                + "{\"code\":\"\",\"title\":\"空编号\",\"module\":\"M01\",\"projectCode\":\"PRJ-AP\"},"
                                + "{\"code\":\"CASE-B\",\"title\":\"B\",\"module\":\"M01\",\"projectCode\":\"PRJ-AP\"}]"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("导入存在失败行，整批拒绝"))
                .andExpect(jsonPath("$.failures[0]").value(org.hamcrest.Matchers.containsString("编号为空")));
    }

    @Test
    @DisplayName("正例：批量导入全合法即全落（imported=2）")
    void importAllSucceed() throws Exception {
        mvc.perform(post("/api/v1/testing/case-imports")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"code\":\"CASE-X1\",\"title\":\"X1\",\"module\":\"M01\",\"projectCode\":\"PRJ-AP\"},"
                                + "{\"code\":\"CASE-X2\",\"title\":\"X2\",\"module\":\"M02\",\"projectCode\":\"PRJ-AP\"}]"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.imported").value(2));
    }

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名提评审）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(post("/api/v1/testing/cases/CASE-01/review-pass"))
                .andExpect(status().isUnauthorized());
    }
}
