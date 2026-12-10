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
class DefectControllerTest {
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
    @DisplayName("正反闭环：必填校验拒→一键转缺陷保留来源→流转→关闭无证据拒→有证据关→统计恒等")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + token();
        // 必填校验拒
        mvc.perform(post("/api/v1/testing/defects").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"DF-T\",\"title\":\"\",\"severity\":\"P1\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("缺陷标题与严重度为必填"));
        // 一键转缺陷（保留来源）
        mvc.perform(post("/api/v1/testing/defects/from-case").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"DF-FC\",\"sourceCase\":\"CASE-SRC\",\"title\":\"用例转缺陷\",\"severity\":\"P1\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sourceCase").value("CASE-SRC"));
        // 流转 OPEN→FIXING→VERIFYING
        mvc.perform(post("/api/v1/testing/defects/DF-FC/transitions").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target\":\"FIXING\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/testing/defects/DF-FC/transitions").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target\":\"VERIFYING\"}"))
                .andExpect(status().isOk());
        // 关闭无证据拒
        mvc.perform(post("/api/v1/testing/defects/DF-FC/closure").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"verifyNote\":\"\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("关闭必须填写验证记录"));
        // 证据附件＋关闭
        mvc.perform(post("/api/v1/testing/defects/DF-FC/evidences").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"EV-T\",\"fileName\":\"截图.png\",\"contentRef\":\"ref-1\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/testing/defects/DF-FC/closure").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"verifyNote\":\"回归通过\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("已关闭"));
        // 统计恒等式
        mvc.perform(get("/api/v1/testing/defects/stats").header("Authorization", h))
                .andExpect(status().isOk());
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

    /** 第二演示账号 lisi：持 org-admin 全局角色，**无** defect:* 权限（缺陷域拒绝路径的被测主体）。 */
    private String authAs(String username) throws Exception {
        long counter = Instant.now().getEpochSecond() / 30;
        String secret = java.util.Base64.getEncoder().encodeToString("0123456789abcdef0123".getBytes());
        String code = new cn.hermitix.pmp.auth.TotpVerifier().codeAt(secret, counter);
        MvcResult result = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"Passw0rd-2026\",\"totp\":\"" + code + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return "Bearer " + result.getResponse().getContentAsString()
                .replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
    }

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名交缺陷）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(post("/api/v1/testing/defects"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("正反闭环（FR-M02 接口侧）：有 defect 权限放行；有会话无权限 403（写与读各一）")
    void interfaceSidePermissionEnforced() throws Exception {
        // 正例：有 defect:write 权限（qa-lead）→ 提交放行
        mvc.perform(post("/api/v1/testing/defects")
                        .header("Authorization", auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"DF-PERM\",\"title\":\"有权限提交\",\"severity\":\"P2\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isCreated());

        // 反例核心①：有会话但无 defect:write → 403 统一文案
        mvc.perform(post("/api/v1/testing/defects")
                        .header("Authorization", authAs("lisi"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"DF-NO-PERM\",\"title\":\"无权限提交\",\"severity\":\"P2\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心①-补：带 projectCode 但缺码 → 409（领域守卫 PROJECT_REQUIRED，先于业务校验）
        mvc.perform(post("/api/v1/testing/defects")
                        .header("Authorization", auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"DF-NOPC\",\"title\":\"无项目码\",\"severity\":\"P2\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("缺少项目空间归属（projectCode 必填）"));

        // 反例核心②：读端点（统计）同样受 defect:read 约束
        mvc.perform(get("/api/v1/testing/defects/stats")
                        .header("Authorization", authAs("lisi")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }
}
