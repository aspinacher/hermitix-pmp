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
class ReleaseControllerTest {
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

    /** 测试隔离纪律（S7 教训）：凡断言全局计数的用例，本方法内自建发布单＋检查单。 */
    private String freshOrder(String code) throws Exception {
        mvc.perform(post("/api/v1/release/orders")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\",\"version\":\"v1.0.0\",\"environment\":\"test\",\"projectCode\":\"p1\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/release/orders/" + code + "/sheets")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[\"CK-A\",\"CK-B\"]"))
                .andExpect(status().isCreated());
        return code;
    }

    private void confirmAll(String code, String status) throws Exception {
        for (String item : new String[] {"CK-A", "CK-B"}) {
            mvc.perform(post("/api/v1/release/orders/" + code + "/checks/" + item)
                            .header("Authorization", "Bearer " + zhang())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"status\":\"" + status + "\",\"confirmer\":\"zhangqm\"}"))
                    .andExpect(status().isOk());
        }
    }

    @BeforeEach
    void login() throws Exception {
        zhang();
    }

    @Test
    @DisplayName("反例：未全勾禁放行（409 同款）")
    void releaseBlockedWhenIncomplete() throws Exception {
        freshOrder("REL-T1");
        mvc.perform(post("/api/v1/release/orders/REL-T1/checks/CK-A")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"PASSED\",\"confirmer\":\"zhangqm\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/release/orders/REL-T1/release")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("检查项未全部确认，禁止放行"));
    }

    @Test
    @DisplayName("反例：有失败项禁放行（409）")
    void releaseBlockedWhenFailed() throws Exception {
        freshOrder("REL-T2");
        mvc.perform(post("/api/v1/release/orders/REL-T2/checks/CK-A")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"PASSED\",\"confirmer\":\"zhangqm\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/release/orders/REL-T2/checks/CK-B")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"FAILED\",\"confirmer\":\"zhangqm\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/release/orders/REL-T2/release")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("存在不通过检查项，禁止放行"));
    }

    @Test
    @DisplayName("正例：全勾通过后放行（status=RELEASED）")
    void releaseSucceeds() throws Exception {
        freshOrder("REL-T3");
        confirmAll("REL-T3", "PASSED");
        mvc.perform(post("/api/v1/release/orders/REL-T3/release")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RELEASED"));
    }

    @Test
    @DisplayName("反例：验收项未全过禁完成＋签收后只读（reopen 后才可重签）")
    void acceptanceFlowWithReadonly() throws Exception {
        mvc.perform(post("/api/v1/release/acceptances")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"AC-T1\",\"releaseCode\":\"REL-1\",\"requirementCodes\":[\"FR-M07\",\"FR-M08\"]}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/release/acceptances/AC-T1/signs")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requirementCode\":\"FR-M07\",\"verdict\":\"ACCEPTED\",\"signer\":\"customer\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/release/acceptances/AC-T1/completion")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("验收项未全部签收通过，禁止完成"));
        // 签收后只读：二次签收拒
        mvc.perform(post("/api/v1/release/acceptances/AC-T1/signs")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requirementCode\":\"FR-M07\",\"verdict\":\"RETURNED\",\"signer\":\"customer\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("条目已签收，只读（需重开后重签）"));
        // reopen 后重签再完成
        mvc.perform(post("/api/v1/release/acceptances/AC-T1/items/FR-M07/reopen")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/release/acceptances/AC-T1/signs")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requirementCode\":\"FR-M07\",\"verdict\":\"ACCEPTED\",\"signer\":\"customer\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/release/acceptances/AC-T1/signs")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requirementCode\":\"FR-M08\",\"verdict\":\"ACCEPTED\",\"signer\":\"customer\"}"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v1/release/acceptances/AC-T1/completion")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.completed").value(true));
        // 已完成禁再签
        mvc.perform(post("/api/v1/release/acceptances/AC-T1/signs")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"requirementCode\":\"FR-M08\",\"verdict\":\"RETURNED\",\"signer\":\"customer\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("验收单已完成，只读"));
    }

    @Test
    @DisplayName("正例：复盘可关联发布单（201）")
    void retrospectiveLink() throws Exception {
        mvc.perform(post("/api/v1/release/orders/REL-1/retrospectives")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"retroCode\":\"RET-T1\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名探发布单）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/release/orders"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("正反闭环（FR-M02 接口侧＋条目裁剪）：有权限放行；无权限 403；非成员不见他人发布单；发布单必须归属项目")
    void interfaceSidePermissionAndClippingEnforced() throws Exception {
        // 正例：有 release:write（qa-lead）→ 建发布单放行 201
        mvc.perform(post("/api/v1/release/orders")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"REL-PERM\",\"version\":\"v2.0.0\",\"environment\":\"test\",\"projectCode\":\"p1\"}"))
                .andExpect(status().isCreated());

        // 反例核心①：有会话但无 release:write → 写 403 统一文案
        mvc.perform(post("/api/v1/release/orders")
                        .header("Authorization", "Bearer " + token("wangwu", "Passw0rd-2026"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"REL-NO-PERM\",\"version\":\"v2.0.0\",\"environment\":\"test\",\"projectCode\":\"p1\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：非成员读发布单列表 → 条目裁剪（200 且不含他人项目的单，禁泄露）
        MvcResult clipped = mvc.perform(get("/api/v1/release/orders")
                        .header("Authorization", "Bearer " + token("wangwu", "Passw0rd-2026")))
                .andExpect(status().isOk())
                .andReturn();
        String clippedJson = clipped.getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertFalse(clippedJson.contains("REL-PERM"),
                "非成员不得见他人项目的发布单（禁数据越权）: " + clippedJson);

        // 反例核心③：发布单必须归属项目（无 projectCode → 409）
        mvc.perform(post("/api/v1/release/orders")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"REL-NO-PROJ\",\"version\":\"v2.0.0\",\"environment\":\"test\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("发布单必须归属项目"));
    }
}
