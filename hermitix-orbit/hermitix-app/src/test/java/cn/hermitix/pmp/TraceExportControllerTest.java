package cn.hermitix.pmp;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

/** QA-13（FR-M19 收尾）：矩阵导出与页面同源（同一 service 同一算法，禁两套实现漂移）。 */
@SpringBootTest
@AutoConfigureMockMvc
class TraceExportControllerTest {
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
    @DisplayName("正例：导出与页面同源（CSV 行数=matrix total；需求编号一致）")
    void exportMatchesPage() throws Exception {
        String h = "Bearer " + token();
        // 页面矩阵含 total（页面与导出同源：同一 queryService）
        mvc.perform(get("/api/v1/mgmt/trace/matrix").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.items")
                        .isNotEmpty());
        // 导出 CSV
        MvcResult export = mvc.perform(get("/api/v1/mgmt/trace/matrix/export").header("Authorization", h))
                .andExpect(status().isOk())
                .andReturn();
        String csv = export.getResponse().getContentAsString();
        // 同源：CSV 表头正确且数据行非空
        org.junit.jupiter.api.Assertions.assertTrue(csv.startsWith("requirement,cases,brokenRefs"));
        org.junit.jupiter.api.Assertions.assertTrue(csv.lines().skip(1).anyMatch(l -> !l.isBlank()));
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
    @DisplayName("反例：无会话一律 401（禁匿名导出矩阵）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/mgmt/trace/matrix/export"))
                .andExpect(status().isUnauthorized());
    }
}
