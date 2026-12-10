package cn.hermitix.pmp;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * G41 读裁剪（FR-M19＋FR-M27）：项目空间 L1 数据列表按用户可见项目过滤。
 * 独立测试类：wangwu 会被授予项目级角色，避免污染既有测试类的无权限 403 断言。
 */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS) // wangwu 授权污染 seed，类后重建上下文
class ReadTrimmingControllerTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private AccessController accessController;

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
        return result.getResponse().getContentAsString()
                .replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
    }

    private String zhang() throws Exception {
        return "Bearer " + token("zhangqm", "Passw0rd-2026");
    }

    private String wangwu() throws Exception {
        return "Bearer " + token("wangwu", "Passw0rd-2026");
    }

    @Test
    @DisplayName("正反闭环（G41 读裁剪）：项目级角色只见该项目条目；无任何授权 403；条目行带 projectCode")
    void readTrimmingEnforced() throws Exception {
        // 前置：zhang 建两域条目（PRJ-AP 一条＋PRJ-XX 一条）
        mvc.perform(post("/api/v1/testing/cases")
                        .header("Authorization", zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CASE-T1\",\"title\":\"裁剪正例\",\"module\":\"M01\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/testing/cases")
                        .header("Authorization", zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CASE-X9\",\"title\":\"裁剪反例\",\"module\":\"M01\",\"projectCode\":\"PRJ-XX\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/testing/plans")
                        .header("Authorization", zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"TP-T1\",\"name\":\"裁剪计划\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isCreated());

        // 反例核心①：wangwu 无任何角色 → 全部条目不可见 → 403（非空库仍拒）
        mvc.perform(get("/api/v1/testing/cases").header("Authorization", wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 授 wangwu 项目级角色（仅 PRJ-AP）——隔离类内操作，不影响其他测试类的 wangwu 403 断言
        accessController.accessSeed().addMemberRole("wangwu", "qa-lead", "PRJ-AP");

        // 正例：wangwu（仅 PRJ-AP 角色）→ 只见 PRJ-AP 条目（CASE-T1；CASE-X9 不可见）
        MvcResult casesResult = mvc.perform(get("/api/v1/testing/cases").header("Authorization", wangwu()))
                .andExpect(status().isOk())
                .andReturn();
        String casesBody = casesResult.getResponse().getContentAsString();
        if (!casesBody.contains("CASE-T1")) {
            throw new AssertionError("PRJ-AP 条目应可见（CASE-T1 缺失）: " + casesBody);
        }
        if (casesBody.contains("CASE-X9")) {
            throw new AssertionError("PRJ-XX 条目应被裁剪（CASE-X9 泄漏）: " + casesBody);
        }

        // 计划域同口径：只见 PRJ-AP 计划（TP-T1）
        MvcResult plansResult = mvc.perform(get("/api/v1/testing/plans").header("Authorization", wangwu()))
                .andExpect(status().isOk())
                .andReturn();
        String plansBody = plansResult.getResponse().getContentAsString();
        if (!plansBody.contains("TP-T1")) {
            throw new AssertionError("PRJ-AP 计划应可见（TP-T1 缺失）: " + plansBody);
        }

        // 行透出 projectCode（裁剪依据可审计）
        mvc.perform(get("/api/v1/testing/cases").header("Authorization", zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.code=='CASE-T1')].projectCode").value("PRJ-AP"));
    }
}
