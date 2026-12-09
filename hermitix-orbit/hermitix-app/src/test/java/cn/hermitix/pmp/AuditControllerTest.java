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
class AuditControllerTest {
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

    private String auth() throws Exception {
        return "Bearer " + token("zhangqm", "Passw0rd-2026");
    }

    @Test
    @DisplayName("正反闭环：留痕（操作者服务端定）→按对象查→业务对象禁清→演示对象可清")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + token("zhangqm", "Passw0rd-2026");
        // 留痕（操作者=zhangqm 服务端定）
        mvc.perform(post("/api/v1/mgmt/audit").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"objectType\":\"DEMO_CASE\",\"objectCode\":\"CASE-A\",\"beforeValue\":\"DRAFT\",\"afterValue\":\"EXECUTED\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.operator").value("zhangqm"));
        // 按对象查
        mvc.perform(get("/api/v1/mgmt/audit?objectType=DEMO_CASE&objectCode=CASE-A").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
        // 业务对象禁清
        mvc.perform(post("/api/v1/mgmt/audit/purge").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"objectType\":\"REQUIREMENT\",\"objectCode\":\"FR-1\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("非法清理范围")));
        // 演示对象可清
        mvc.perform(post("/api/v1/mgmt/audit/purge").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"objectType\":\"DEMO_CASE\",\"objectCode\":\"CASE-A\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.purged").value(1));
    }

    @Test
    @DisplayName("正反闭环（FR-M03 按权限查询＋分权清理）：审计查询需 audit:read；清理需 audit:purge；无权限者一律 403")
    void permissionEnforced() throws Exception {
        // 正例：有 audit:read（platform-admin）→ 查审计放行 200
        mvc.perform(get("/api/v1/mgmt/audit").header("Authorization", auth()))
                .andExpect(status().isOk());

        // 反例核心①：有会话但无 audit:read → 查审计 403 统一文案（审计含操作者/前后值等高敏数据）
        mvc.perform(get("/api/v1/mgmt/audit").header("Authorization", "Bearer " + token("wangwu", "Passw0rd-2026")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无 audit:purge → 清理 403（高危不可逆动作独立授权）
        mvc.perform(post("/api/v1/mgmt/audit/purge")
                        .header("Authorization", "Bearer " + token("wangwu", "Passw0rd-2026"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"objectType\":\"DEMO\",\"objectCode\":\"X\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名写审计）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(post("/api/v1/mgmt/audit"))
                .andExpect(status().isUnauthorized());
    }
}
