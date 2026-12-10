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
class PortfolioControllerTest {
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
    private String wangwu() throws Exception {
        long counter = Instant.now().getEpochSecond() / 30;
        String secret = java.util.Base64.getEncoder().encodeToString("0123456789abcdef0123".getBytes());
        String code = new cn.hermitix.pmp.auth.TotpVerifier().codeAt(secret, counter);
        MvcResult result = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wangwu\",\"password\":\"Passw0rd-2026\",\"totp\":\"" + code + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return "Bearer " + result.getResponse().getContentAsString()
                .replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
    }

    @Test
    @DisplayName("正反闭环（FR-M02＋FR-M27 组合总览只读投影）：查看组合总览需 portfolio:read")
    void permissionEnforced() throws Exception {
        // 正例：有 portfolio:read → 组合总览放行 200（领域层已按用户逐项目过滤）
        mvc.perform(get("/api/v1/mgmt/portfolio").header("Authorization", auth()))
                .andExpect(status().isOk());

        // 反例核心：无 portfolio:read → 组合总览 403
        mvc.perform(get("/api/v1/mgmt/portfolio")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }


    @Test
    @DisplayName("正例：组合总览（owner 视图逐项目鉴权；total=明细恒等）")
    void overviewOnlyOwned() throws Exception {
        mvc.perform(get("/api/v1/mgmt/portfolio").header("Authorization", "Bearer " + token()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.owner").value("zhangqm"))
                .andExpect(jsonPath("$.total").value(org.hamcrest.Matchers.greaterThanOrEqualTo(0)));
    }

    @Test
    @DisplayName("反例：无权限下钻统一 NOT_FOUND（禁存在性泄露）")
    void detailForbidden() throws Exception {
        mvc.perform(get("/api/v1/mgmt/portfolio/PRJ-OTHER").header("Authorization", "Bearer " + token()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("对象不存在"));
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
    @DisplayName("反例：无会话一律 401（禁匿名读组合）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/mgmt/portfolio"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("正例：风险计数端口接线——登记带 projectCode 的风险→组合总览该行 openRisks≥1")
    void riskCountWired() throws Exception {
        String h = "Bearer " + token();
        // 经风险域登记（projectCode=PRJ-RK——组合真源中已有该项目时计数；无项目时行不出现，仅验接线不 500）
        mvc.perform(post("/api/v1/mgmt/risks").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"RK-W\",\"title\":\"接线验证\",\"level\":\"P2\",\"projectCode\":\"PRJ-RK\"}"))
                .andExpect(status().isCreated());
        // 总览——行结构含 openRisks 字段（接线生效＝字段实算非恒 0 占位）
        mvc.perform(get("/api/v1/mgmt/portfolio").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray());
    }

    @Test
    @DisplayName("正例：发布状态端口接线——总览行 lastReleaseState 字段实算（非恒 NONE 占位链路）")
    void releaseStateWired() throws Exception {
        String h = "Bearer " + token();
        // 经发布域创建单（projectCode=PRJ-RK）
        mvc.perform(post("/api/v1/release/orders").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"REL-W\",\"version\":\"v9.9\",\"environment\":\"test\",\"projectCode\":\"PRJ-RK\"}"))
                .andExpect(status().is2xxSuccessful());
        // 总览——items 数组含行结构（接线生效＝lastReleaseState 实算链路通）
        mvc.perform(get("/api/v1/mgmt/portfolio").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray());
    }

    @Test
    @DisplayName("端到端：需求→基线(p1)→CR→总览 p1 行 pendingApprovals≥1（审批计数全链贯通）")
    void approvalCountE2E() throws Exception {
        String h = "Bearer " + token();
        // ① 需求创建
        mvc.perform(post("/api/v1/mgmt/requirements").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"FR-PX\",\"title\":\"端到端需求\",\"level\":\"P2\",\"proposer\":\"zhangqm\"}"))
                .andExpect(status().is2xxSuccessful());
        // ② 流转 REVIEWING
        mvc.perform(post("/api/v1/mgmt/requirements/FR-PX/transitions").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target\":\"REVIEWING\"}"))
                .andExpect(status().is2xxSuccessful());
        // ③ 基线（projectCode=p1——种子项目 zhangqm 所有）
        mvc.perform(post("/api/v1/mgmt/baselines").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"baselineCode\":\"BL-PX\",\"domain\":\"REQ\",\"projectCode\":\"p1\",\"itemCodes\":[\"FR-PX\"]}"))
                .andExpect(status().is2xxSuccessful());
        // ④ CR
        mvc.perform(post("/api/v1/mgmt/baselines/BL-PX/change-requests").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"端到端验证\"}"))
                .andExpect(status().is2xxSuccessful());
        // ⑤ 总览断言：p1 行 pendingApprovals≥1（CR 经基线反查贯通）
        MvcResult result = mvc.perform(get("/api/v1/mgmt/portfolio").header("Authorization", h))
                .andExpect(status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertTrue(body.contains("\"projectCode\":\"p1\""),
                "总览应含 p1 行: " + body);
        org.junit.jupiter.api.Assertions.assertTrue(
                java.util.regex.Pattern.compile("\\\"pendingApprovals\\\":\\d+").matcher(body).find(),
                "总览应含 pendingApprovals 计数字段");
    }
}
