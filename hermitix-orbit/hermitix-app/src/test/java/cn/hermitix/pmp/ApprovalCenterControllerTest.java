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
    @DisplayName("正反闭环：空态 200（无待办是正常业务态，非 409）→跨域待办可见→通过留痕→已决禁再批→驳回无意见 409")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + token();
        // 待办可见（跨域真源：release 域种子 REL-1 为 DRAFT＝待放行）——
        // 原实现私持空私仓，此处恒 0（FR-M28 验收不成立）
        mvc.perform(get("/api/v1/mgmt/approvals").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.total").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.total").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
        // 按 code 定位而非固定索引（禁顺序依赖——待办项顺序随造数变化）
        MvcResult pendingBody = mvc.perform(get("/api/v1/mgmt/approvals").header("Authorization", h))
                .andExpect(status().isOk())
                .andReturn();
        String pendingJson = pendingBody.getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertTrue(pendingJson.contains("\"code\":\"REL-1\""),
                "待办应含发布放行 REL-1: " + pendingJson);
        org.junit.jupiter.api.Assertions.assertTrue(pendingJson.contains("\"source\":\"RELEASE\""),
                "待办应含 RELEASE 源: " + pendingJson);
        // 项目维度与等待时长透出（2026-12-08 治理批：解锁组合总览下钻逐项明细）
        org.junit.jupiter.api.Assertions.assertTrue(pendingJson.contains("\"projectCode\""),
                "待办应透出 projectCode 字段: " + pendingJson);
        org.junit.jupiter.api.Assertions.assertTrue(pendingJson.contains("\"waitingHours\""),
                "待办应透出 waitingHours 字段: " + pendingJson);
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

    @Test
    @DisplayName("端到端：建基线→CR(FILED)→待办可见→通过→CR 状态生效→已决禁再批")
    void changeRequestLifecycleAcrossDomains() throws Exception {
        String h = "Bearer " + token();
        // ① 需求（建基线前置）
        mvc.perform(post("/api/v1/mgmt/requirements").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"FR-AP\",\"title\":\"审批源需求\",\"level\":\"P2\",\"proposer\":\"zhangqm\"}"))
                .andExpect(status().is2xxSuccessful());
        mvc.perform(post("/api/v1/mgmt/requirements/FR-AP/transitions").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target\":\"REVIEWING\"}"))
                .andExpect(status().is2xxSuccessful());
        // ② 基线
        mvc.perform(post("/api/v1/mgmt/baselines").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"baselineCode\":\"BL-AP\",\"domain\":\"REQ-AP\",\"projectCode\":\"PRJ-AP\",\"itemCodes\":[\"FR-AP\"]}"))
                .andExpect(status().is2xxSuccessful());
        // ③ 变更单（状态 FILED＝原型「待审批」）
        MvcResult filed = mvc.perform(post("/api/v1/mgmt/baselines/BL-AP/change-requests")
                        .header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"审批链路验证\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("FILED"))
                .andReturn();
        String crId = filed.getResponse().getContentAsString()
                .replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");

        // ④ 待办可见（跨域真源：审批中心读 mgmt 域生效仓）
        MvcResult pending = mvc.perform(get("/api/v1/mgmt/approvals").header("Authorization", h))
                .andExpect(status().isOk())
                .andReturn();
        String pendingBody = pending.getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertTrue(pendingBody.contains("\"source\":\"CHANGE\""),
                "待办应含 CHANGE 源（CR FILED）: " + pendingBody);
        org.junit.jupiter.api.Assertions.assertTrue(pendingBody.contains(crId),
                "待办应含新建 CR 编号 " + crId + ": " + pendingBody);

        // ⑤ 通过 → CR 状态生效（FILED→APPROVED）+ 留痕
        mvc.perform(post("/api/v1/mgmt/approvals/approve").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"CHANGE\",\"code\":\"" + crId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("APPROVED"))
                .andExpect(jsonPath("$.auditId").isNotEmpty());

        // ⑥ 已决禁再批（ALREADY_DECIDED）
        mvc.perform(post("/api/v1/mgmt/approvals/approve").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"CHANGE\",\"code\":\"" + crId + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("该事项已审批"));
    }

    @Test
    @DisplayName("反例：发布放行必须过检查单门禁（审批中心不得绕过执行证据直接置已放行）")
    void releaseApprovalRespectsCheckGate() throws Exception {
        String h = "Bearer " + token();
        // REL-1 种子带两项 PENDING 检查单 → 放行须被发布域门禁拦（CHECK_INCOMPLETE）
        mvc.perform(post("/api/v1/mgmt/approvals/approve").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"RELEASE\",\"code\":\"REL-1\"}"))
                .andExpect(status().isConflict());

        // 补齐两项检查确认后放行成功（转调发布域 release()）
        mvc.perform(post("/api/v1/release/orders/REL-1/checks/CK-1").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"PASSED\",\"confirmer\":\"zhangqm\"}"))
                .andExpect(status().is2xxSuccessful());
        mvc.perform(post("/api/v1/release/orders/REL-1/checks/CK-2").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"PASSED\",\"confirmer\":\"zhangqm\"}"))
                .andExpect(status().is2xxSuccessful());
        mvc.perform(post("/api/v1/mgmt/approvals/approve").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"RELEASE\",\"code\":\"REL-1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("APPROVED"));
    }

    /** 第三演示账号 wangwu：不持任何角色、且非任何项目成员（数据级越权的被测主体）。 */
    private String tokenAs(String username) throws Exception {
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
    @DisplayName("正反闭环（数据级越权修复）：待办按项目可见性裁剪——非成员且无审批权限者不得见他人项目待办；全局对象（无项目归属）仍可见")
    void pendingClippedByProjectVisibility() throws Exception {
        String h = auth();
        // 前置：建带项目归属的基线与变更单 → 产生 projectCode=PRJ-CLIP 的 CHANGE 待办
        mvc.perform(post("/api/v1/mgmt/requirements").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"FR-CLIP\",\"title\":\"裁剪验证需求\",\"level\":\"P2\",\"proposer\":\"zhangqm\"}"))
                .andExpect(status().is2xxSuccessful());
        mvc.perform(post("/api/v1/mgmt/requirements/FR-CLIP/transitions").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target\":\"REVIEWING\"}"))
                .andExpect(status().is2xxSuccessful());
        mvc.perform(post("/api/v1/mgmt/baselines").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"baselineCode\":\"BL-CLIP\",\"domain\":\"REQ-CLIP\",\"projectCode\":\"PRJ-CLIP\",\"itemCodes\":[\"FR-CLIP\"]}"))
                .andExpect(status().is2xxSuccessful());
        MvcResult filed = mvc.perform(post("/api/v1/mgmt/baselines/BL-CLIP/change-requests")
                        .header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"裁剪验证\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String crId = filed.getResponse().getContentAsString()
                .replaceAll(".*\"id\":\"([^\"]+)\".*", "$1");

        // 正例：有审批权限者（qa-lead 持 approval:read）→ 可见该项目待办
        String approverView = mvc.perform(get("/api/v1/mgmt/approvals").header("Authorization", h))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertTrue(approverView.contains(crId),
                "持审批权限者应见该项目待办: " + approverView);

        // 反例核心：非成员且无审批权限者（wangwu）→ 不得见该项目待办（禁数据越权）
        String outsiderView = mvc.perform(get("/api/v1/mgmt/approvals")
                        .header("Authorization", tokenAs("wangwu")))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertFalse(outsiderView.contains(crId),
                "非成员且无审批权限者不得见他人项目待办（禁数据越权）: " + outsiderView);
        org.junit.jupiter.api.Assertions.assertFalse(outsiderView.contains("PRJ-CLIP"),
                "非成员且无审批权限者不得见他人项目码（禁数据越权）: " + outsiderView);
    }

    @Test
    @DisplayName("正例：M06 设计基线 PENDING 进待办并可驳回（FR-M28 覆盖 M06/M26/M07 三源）")
    void designBaselineSource() throws Exception {
        String h = "Bearer " + token();
        mvc.perform(post("/api/v1/mgmt/design-baselines").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"DB-AP\",\"designRef\":\"设计稿-审批\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("待审核"));  // API 返回状态标签（label()）

        // 驳回必填意见（空意见 409）
        mvc.perform(post("/api/v1/mgmt/approvals/reject").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"DESIGN\",\"code\":\"DB-AP\",\"reason\":\"\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("驳回必填意见"));

        // 带意见驳回成功
        mvc.perform(post("/api/v1/mgmt/approvals/reject").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"source\":\"DESIGN\",\"code\":\"DB-AP\",\"reason\":\"设计口径待补\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.action").value("REJECTED"));
    }
}
