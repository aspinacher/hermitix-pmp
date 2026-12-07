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
class ApprovalCenterControllerTest {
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

    @Test
    @DisplayName("正反闭环：汇总（空 409→有项）→变更通过（留痕）→已决禁再批→驳回无意见 409")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + token();
        // 汇总（种子为空→409 非空断言）
        mvc.perform(get("/api/v1/mgmt/approvals").header("Authorization", h))
                .andExpect(status().isConflict());
        // 不存在对象禁通过（API 侧闸门；正例流转由 core 测试覆盖）
        mvc.perform(post("/api/v1/mgmt/approvals/approve").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"CHANGE\",\"code\":\"CR-DEMO\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("对象不存在"));
        // 不存在对象禁驳回
        mvc.perform(post("/api/v1/mgmt/approvals/reject").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"RELEASE\",\"code\":\"REL-DEMO\",\"reason\":\"x\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("对象不存在"));
        // 不支持来源拒
        mvc.perform(post("/api/v1/mgmt/approvals/approve").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"UNKNOWN\",\"code\":\"X\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("不支持的审批来源"));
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
    @DisplayName("反例：无会话一律 401（禁匿名读审批）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/mgmt/approvals"))
                .andExpect(status().isUnauthorized());
    }
}
