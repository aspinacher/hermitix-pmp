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
class TraceControllerTest {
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

    @BeforeEach
    void login() throws Exception {
        zhang();
    }

    @Test
    @DisplayName("正例：追溯矩阵含 FR-M06（基线＋引用者）且 consistent=true")
    void matrixConsistent() throws Exception {
        mvc.perform(get("/api/v1/mgmt/trace/matrix").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.consistent").value(true))
                .andExpect(jsonPath("$.items[0].requirement").value("FR-M06"));
    }

    @Test
    @DisplayName("正例：快照差异（同快照比对 added/removed 空）")
    void diffSelfIsEmpty() throws Exception {
        mvc.perform(get("/api/v1/mgmt/trace/baselines/BL-REQ-1/diff/BL-REQ-1")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.added").isEmpty())
                .andExpect(jsonPath("$.removed").isEmpty());
    }

    @Test
    @DisplayName("反例：差异的快照不存在 404 同款（禁拿空集冒充无差异）")
    void diffMissingSnapshotNotFound() throws Exception {
        mvc.perform(get("/api/v1/mgmt/trace/baselines/BL-REQ-1/diff/BL-NO")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("基线快照不存在"));
    }

    @Test
    @DisplayName("正例：变更影响面＝FR-M06 的引用者（CASE-01）")
    void impactReturnsReferencers() throws Exception {
        mvc.perform(get("/api/v1/mgmt/trace/requirements/FR-M06/impact")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.impacted[0]").value("CASE-01"));
    }

    @Test
    @DisplayName("正反闭环：意见提交→resolved 标记（只增不删，无删改端口）")
    void commentAppendThenResolve() throws Exception {
        mvc.perform(post("/api/v1/mgmt/trace/comments")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"C-T1\",\"targetCode\":\"FR-M06\",\"targetKind\":\"REQ\",\"author\":\"zhangqm\",\"content\":\"口径待确认\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.resolved").value(false));
        mvc.perform(post("/api/v1/mgmt/trace/comments/C-T1/resolve")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resolved\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resolved").value(true));
        // 原文不变（只增不删：禁改内容）
        mvc.perform(get("/api/v1/mgmt/trace/comments").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].content").value("口径待确认"));
    }

    @Test
    @DisplayName("反例：resolve 不存在的意见 404")
    void resolveMissingCommentNotFound() throws Exception {
        mvc.perform(post("/api/v1/mgmt/trace/comments/C-NO/resolve")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resolved\":true}"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名读追溯）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/mgmt/trace/matrix"))
                .andExpect(status().isUnauthorized());
    }
}
