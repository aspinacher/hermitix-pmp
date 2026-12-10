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

/** QA-07（FR-M19）：全局追溯断链检测＋关键词检索（并入 M06 TraceController 路由）。 */
@SpringBootTest
@AutoConfigureMockMvc
class TraceSearchControllerTest {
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
    @DisplayName("正例：建需求→建用例→断链暴露＋检索定位原文")
    void brokenLinksAndSearch() throws Exception {
        // 建孤儿用例（module 指向不存在需求）→ 断链必含
        mvc.perform(post("/api/v1/testing/cases").header("Authorization", auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CASE-ORPHAN\",\"title\":\"孤儿\",\"module\":\"FR-NOPE\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isCreated());
        MvcResult bl = mvc.perform(get("/api/v1/mgmt/trace/broken-links").header("Authorization", auth()))
                .andExpect(status().isOk())
                .andReturn();
        String body = bl.getResponse().getContentAsString();
        System.out.println("BROKEN=" + body);
        org.springframework.test.util.JsonPathExpectationsHelper helper =
                new org.springframework.test.util.JsonPathExpectationsHelper("$.total");
        helper.assertValue(body, org.hamcrest.Matchers.greaterThan(0));  // 断链数随种子覆盖缺口变化——断言「有断链显式暴露」
        // 建可检索对象（需求标题）后检索定位
        mvc.perform(post("/api/v1/mgmt/requirements").header("Authorization", auth())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"FR-SRCH\",\"title\":\"可检索独特词\",\"level\":\"P1\",\"proposer\":\"zhangqm\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/v1/mgmt/trace/search?q=可检索独特词").header("Authorization", auth()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(org.hamcrest.Matchers.greaterThan(0)))
                .andExpect(jsonPath("$.items[0].domain").value("REQUIREMENT"));
    }

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名查断链）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/mgmt/trace/broken-links"))
                .andExpect(status().isUnauthorized());
    }
}
