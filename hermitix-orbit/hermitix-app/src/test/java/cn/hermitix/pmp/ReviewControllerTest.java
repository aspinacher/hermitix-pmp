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
class ReviewControllerTest {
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
    @DisplayName("正反闭环（FR-M02 接口侧＋关键状态变更权限）：查看需 review:read；发起与意见需 review:write；通过/驳回需 review:decide")
    void permissionEnforced() throws Exception {
        // 正例：有 review:read → 评审单列表放行 200
        mvc.perform(get("/api/v1/mgmt/reviews").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk());

        // 反例核心①：无 review:read → 查看评审单 403
        mvc.perform(get("/api/v1/mgmt/reviews")
                        .header("Authorization", "Bearer " + wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无 review:write → 发起评审 403（带最小 body）
        mvc.perform(post("/api/v1/mgmt/reviews")
                        .header("Authorization", "Bearer " + wangwu())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心③：无 review:decide → 评审通过 403（关键状态变更独立授权）
        mvc.perform(post("/api/v1/mgmt/reviews/RV-NO-PERM/approval")
                        .header("Authorization", "Bearer " + wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }


    @BeforeEach
    void login() throws Exception {
        zhang();
    }

    @Test
    @DisplayName("正例：评审单列表含种子（RV-1 IN_REVIEW/RV-2 OPEN）")
    void reviewsListed() throws Exception {
        mvc.perform(get("/api/v1/mgmt/reviews").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
    }

    @Test
    @DisplayName("反例核心：驳回无意见拦截（409 同款）＋挂意见后可驳回")
    void rejectRequiresOpenComment() throws Exception {
        mvc.perform(post("/api/v1/mgmt/reviews/RV-1/rejection")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("驳回必须挂未解决意见"));
        mvc.perform(post("/api/v1/mgmt/reviews/RV-1/comments")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"C-R1\",\"author\":\"lisi\",\"content\":\"缺验收口径\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/mgmt/reviews/RV-1/rejection")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("已驳回"));
    }

    @Test
    @DisplayName("反例：有未解决意见禁通过（409）；解决后可过")
    void passRequiresNoOpenComment() throws Exception {
        mvc.perform(post("/api/v1/mgmt/reviews/RV-2/transitions")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target\":\"IN_REVIEW\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/mgmt/reviews/RV-2/comments")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"C-P1\",\"author\":\"lisi\",\"content\":\"口径待确认\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/mgmt/reviews/RV-2/approval")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("存在未解决意见，禁止通过"));
        mvc.perform(post("/api/v1/mgmt/reviews/comments/C-P1/resolve")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resolved\":true}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/mgmt/reviews/RV-2/approval")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("已通过"));
    }

    @Test
    @DisplayName("反例：非法跃迁 409（RV-2 OPEN→PASSED 直跃拒）")
    void illegalTransitionConflict() throws Exception {
        mvc.perform(post("/api/v1/mgmt/reviews/RV-2/transitions")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target\":\"PASSED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("状态流转不被允许"));
    }

    @Test
    @DisplayName("正反闭环：意见列表只增（resolve 后原文不变、条数不减）")
    void commentsAppendOnly() throws Exception {
        mvc.perform(post("/api/v1/mgmt/reviews")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"RV-3\",\"targetCode\":\"DSN-03\",\"kind\":\"DESIGN\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/mgmt/reviews/RV-3/comments")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"C-A1\",\"author\":\"zhangqm\",\"content\":\"补充压测口径\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/mgmt/reviews/comments/C-A1/resolve")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resolved\":true}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/mgmt/reviews/RV-3/comments")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].content").value("补充压测口径"))
                .andExpect(jsonPath("$.items[0].resolved").value(true));
    }

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名探评审单）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/mgmt/reviews"))
                .andExpect(status().isUnauthorized());
    }
}
