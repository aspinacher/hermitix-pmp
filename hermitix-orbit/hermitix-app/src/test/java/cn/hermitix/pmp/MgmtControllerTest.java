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
class MgmtControllerTest {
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
    @DisplayName("正反闭环（FR-M02 接口侧＋FR-M06）：需求查看需 requirement:read；需求维护需 requirement:write；设计评审需 requirement:review")
    void permissionEnforced() throws Exception {
        // 正例：有 requirement:read → 需求列表放行 200
        mvc.perform(get("/api/v1/mgmt/requirements").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk());

        // 反例核心①：无 requirement:read → 查看需求 403
        mvc.perform(get("/api/v1/mgmt/requirements")
                        .header("Authorization", "Bearer " + wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无 requirement:write → 需求维护 403
        mvc.perform(post("/api/v1/mgmt/requirements")
                        .header("Authorization", "Bearer " + wangwu())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心③：无 requirement:review → 设计评审 403（评审与提交分权）
        mvc.perform(post("/api/v1/mgmt/design-baselines/DB-NO-PERM/reviews")
                        .header("Authorization", "Bearer " + wangwu())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approve\":false}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }


    @BeforeEach
    void login() throws Exception {
        zhang();
    }

        @Test
    @DisplayName("正例：需求列表含种子两条（FR-M06 REVIEWING/FR-M07 DRAFT）")
    void requirementsListed() throws Exception {
        // 断言「含两条指定种子」而非「总数为 2」——固定总数会把任何新增需求
        // 误判成种子缺失（测试间状态污染导致假失败，2026-12-08 治理批口径修正）。
        MvcResult result = mvc.perform(get("/api/v1/mgmt/requirements")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertTrue(body.contains("\"code\":\"FR-M06\""),
                "列表应含种子需求 FR-M06: " + body);
        org.junit.jupiter.api.Assertions.assertTrue(body.contains("\"code\":\"FR-M07\""),
                "列表应含种子需求 FR-M07: " + body);
    }

    @Test
    @DisplayName("反例①：非法跃迁 409（FR-M06 已 REVIEWING→BASELINED 合法；DRAFT→BASELINED 拒）")
    void illegalTransitionConflict() throws Exception {
        mvc.perform(post("/api/v1/mgmt/requirements/FR-M07/transitions")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target\":\"BASELINED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("状态流转不被允许"));
        mvc.perform(post("/api/v1/mgmt/requirements/FR-M06/transitions")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target\":\"BASELINED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("已基线"));
    }

    @Test
    @DisplayName("反例③⑤：创建基线返回冻结 hash；二次创建同码 409")
    void baselineImmutableHashAndDuplicateConflict() throws Exception {
        mvc.perform(post("/api/v1/mgmt/baselines")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"baselineCode\":\"BL-T\",\"domain\":\"REQ\",\"itemCodes\":[\"FR-M06\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.contentHash").isString());
        mvc.perform(post("/api/v1/mgmt/baselines")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"baselineCode\":\"BL-T\",\"domain\":\"REQ\",\"itemCodes\":[\"FR-M06\"]}"))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("正例：基线上变更单留痕（CR-<baseline>-<seq>）；挂不存在基线 409")
    void changeRequestTracksBaseline() throws Exception {
        mvc.perform(post("/api/v1/mgmt/baselines")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"baselineCode\":\"BL-CR\",\"domain\":\"REQ\",\"itemCodes\":[\"FR-M06\"]}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/mgmt/baselines/BL-CR/change-requests")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"范围调整\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("CR-BL-CR-1"));
    }

    @Test
    @DisplayName("反例④：设计基线已批准后禁改（409 同款）")
    void designBaselineApprovedIsTerminal() throws Exception {
        mvc.perform(post("/api/v1/mgmt/design-baselines")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"DBL-T\",\"designRef\":\"DSN-01\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("待审核"));
        mvc.perform(post("/api/v1/mgmt/design-baselines/DBL-T/reviews")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approve\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("已批准"));
        mvc.perform(post("/api/v1/mgmt/design-baselines/DBL-T/reviews")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"approve\":false,\"rejectReason\":\"改主意\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("设计基线当前状态不允许该操作"));
    }

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名探测基线）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/mgmt/requirements"))
                .andExpect(status().isUnauthorized());
    }
}
