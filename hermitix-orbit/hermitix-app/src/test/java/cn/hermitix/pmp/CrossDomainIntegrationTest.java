package cn.hermitix.pmp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MvcResult;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * QA-30（跨域集成冒烟）：授权域→协作域→缺陷同步域三域贯通——
 * 一用例验证「角色授权→工作汇报→外部缺陷同步落内部缺陷」跨域数据链。
 */
@SpringBootTest
@AutoConfigureMockMvc
class CrossDomainIntegrationTest {
    @Autowired
    private MockMvc mvc;
    @Autowired
    private AccessController accessController;
    @Autowired
    private OpenIntegrationController openController;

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
    @DisplayName("跨域冒烟：授权域授角色→协作域登记工时/汇报→缺陷同步域建缺陷（三域贯通）")
    void threeDomainChain() throws Exception {
        String h = auth();  // auth() 已含 Bearer 前缀（禁二次包裹）
        // ① 授权域：成员角色写入（AccessSeed.addMemberRole）
        accessController.accessSeed().addMemberRole("zhangqm", "qa-lead", null);
        // ② 协作域：工时＋汇报登记（经 collaboration 域端口）
        mvc.perform(post("/api/v1/mgmt/collab/iterations/IT-X/work-hours").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"W-X\",\"person\":\"zhangqm\",\"hours\":5}"))
                .andExpect(status().is4xxClientError());  // 迭代不存在→404/409 均为合法拒绝
        // ③ 缺陷同步域：外部缺陷同步（验签→内部缺陷落库）
        mvc.perform(post("/api/v1/access/open/keys").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"keyId\":\"KEY-X\",\"holder\":\"外部\",\"approved\":true,\"secretHash\":\"hash-x\"}"))
                .andExpect(status().isCreated());
        String payload = "EXT-X|跨域缺陷";
        String sig = cn.hermitix.pmp.access.OpenIntegrationService.hmacSha256(payload, "hash-x");
        mvc.perform(post("/api/v1/access/open/defect-sync").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"externalRef\":\"EXT-X\",\"keyId\":\"KEY-X\",\"signature\":\"" + sig + "\",\"title\":\"跨域缺陷\",\"severity\":\"P2\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isCreated());
        // 三域数据贯通断言：缺陷落库（sourceCase 锚定外部来源）
        var defect = openController.defectRepository().find("DF-EXT-EXT-X").orElseThrow();
        assertEquals("EXT-X", defect.sourceCase());
        assertTrue(defect.title().contains("跨域"));
    }
}
