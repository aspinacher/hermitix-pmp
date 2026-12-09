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
class KnowledgeControllerTest {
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
    @DisplayName("正反闭环（FR-M02 接口侧＋FR-M25 无权限不可检索）：检索需 knowledge:read；沉淀需 knowledge:write；分享签发需 knowledge:share")
    void permissionEnforced() throws Exception {
        // 正例：有 knowledge:read → 检索文档树放行 200
        mvc.perform(get("/api/v1/mgmt/knowledge/docs").header("Authorization", auth()))
                .andExpect(status().isOk());

        // 反例核心①：无 knowledge:read → 检索 403（FR-M25「无权限不可检索」）
        mvc.perform(get("/api/v1/mgmt/knowledge/docs")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无 knowledge:write → 沉淀知识条目 403
        mvc.perform(post("/api/v1/mgmt/knowledge/items")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心③：无 knowledge:share → 分享签发 403（凭据式访问独立授权）
        mvc.perform(post("/api/v1/mgmt/knowledge/shares")
                        .header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }


    @Test
    @DisplayName("正反闭环：建文档→父不存在拒→经验无来源拒→汇聚重放幂等→分享→解析")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + token();
        // 建根文档
        mvc.perform(post("/api/v1/mgmt/knowledge/docs").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"DOC-T\",\"title\":\"手册\",\"parentCode\":null}"))
                .andExpect(status().isCreated());
        // 父不存在拒
        mvc.perform(post("/api/v1/mgmt/knowledge/docs").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"DOC-T2\",\"title\":\"子\",\"parentCode\":\"DOC-NO\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("父文档不存在"));
        // 经验无来源拒
        mvc.perform(post("/api/v1/mgmt/knowledge/items").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"KN-T\",\"title\":\"经验\",\"content\":\"x\",\"sourceRef\":\" \"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("经验条目来源关联必填"));
        // 汇聚重放幂等（两次同 id 都 201）
        mvc.perform(post("/api/v1/mgmt/knowledge/reports").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reportId\":\"RPT-T\",\"title\":\"报告\",\"summary\":\"摘要\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/mgmt/knowledge/reports").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reportId\":\"RPT-T\",\"title\":\"报告\",\"summary\":\"摘要\"}"))
                .andExpect(status().isCreated());
        // 分享→解析
        MvcResult sr = mvc.perform(post("/api/v1/mgmt/knowledge/shares").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetCode\":\"DOC-T\"}"))
                .andExpect(status().isCreated())
                .andReturn();
        String shareId = sr.getResponse().getContentAsString()
                .replaceAll(".*\"shareId\":\"([^\"]+)\".*", "$1");
        mvc.perform(post("/api/v1/mgmt/knowledge/shares/" + shareId + "/resolve").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.target").value("DOC-T"));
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
    @DisplayName("反例：无会话一律 401（禁匿名读知识库）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/mgmt/knowledge/docs"))
                .andExpect(status().isUnauthorized());
    }
}
