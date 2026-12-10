package cn.hermitix.pmp;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import org.hamcrest.Matchers;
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
class CaseControllerTest {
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
    @DisplayName("正反闭环（FR-M02＋业务数据挂 L1）：新建用例必须带 projectCode（缺→409）；项目视图判定生效（无权限→403）")
    void projectSpaceEnforced() throws Exception {
        // 正例：带 projectCode 且有权限 → 201
        mvc.perform(post("/api/v1/testing/cases")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CASE-L1\",\"title\":\"L1\",\"module\":\"M01\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isCreated());

        // 反例核心①：无 projectCode → 409（领域守卫 PROJECT_REQUIRED，先于业务校验）
        mvc.perform(post("/api/v1/testing/cases")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CASE-NOPC\",\"title\":\"NOPC\",\"module\":\"M01\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("缺少项目空间归属（projectCode 必填）"));

        // 反例核心②：带 projectCode 但无权限（wangwu）→ 403（项目视图判定）
        mvc.perform(post("/api/v1/testing/cases")
                        .header("Authorization", "Bearer " + wangwu())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"CASE-L1W\",\"title\":\"L1W\",\"module\":\"M01\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }


    /** 第二演示账号 lisi：M02 授 org-admin 全局角色，**无** case:* 权限（用例域拒绝路径的被测主体）。 */
    private String lisi() throws Exception {
        return token("lisi", "Passw0rd-2026");
    }

    @BeforeEach
    void login() throws Exception {
        zhang();
    }

    private void createCase(String code) throws Exception {
        mvc.perform(post("/api/v1/testing/cases")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code + "\",\"title\":\"T\",\"module\":\"M01\",\"projectCode\":\"PRJ-AP\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("正例：用例列表非空（存在性断言，不依赖种子当前版本）")
    void casesListed() throws Exception {
        mvc.perform(get("/api/v1/testing/cases").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(Matchers.greaterThanOrEqualTo(1)));
    }

    @Test
    @DisplayName("正反闭环：版本链 append-only＋恢复留痕（版本号递增不倒回）")
    void versionChainAndRestore() throws Exception {
        createCase("TC-V1");
        mvc.perform(post("/api/v1/testing/cases/TC-V1/versions")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"v1\",\"author\":\"zhangqm\",\"steps\":[{\"seq\":1,\"action\":\"a\",\"expected\":\"b\"}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(1));
        mvc.perform(post("/api/v1/testing/cases/TC-V1/versions")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"改坏\",\"author\":\"lisi\",\"steps\":[{\"seq\":1,\"action\":\"a2\",\"expected\":\"b\"}]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(2));
        // 恢复自 v1 → v3（不倒回版本号）
        mvc.perform(post("/api/v1/testing/cases/TC-V1/versions/1/restore")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"author\":\"lisi\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.restoredVersion").value(3));
        mvc.perform(get("/api/v1/testing/cases/TC-V1/versions")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3));
        // v1→v2 差异（改坏了步骤1）
        mvc.perform(get("/api/v1/testing/cases/TC-V1/versions/1/diff/2")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.added").value(0))
                .andExpect(jsonPath("$.removed").value(0));
    }

    @Test
    @DisplayName("反例：版本差异的版本不存在 409（VERSION_NOT_FOUND）")
    void diffMissingVersion() throws Exception {
        createCase("TC-D1");
        mvc.perform(get("/api/v1/testing/cases/TC-D1/versions/1/diff/99")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("用例版本不存在"));
    }

    @Test
    @DisplayName("反例：执行记录锚定当时版本（v1 执行后版本演进，反查仍显 v1）")
    void executionAnchorsVersion() throws Exception {
        createCase("TC-E1");
        mvc.perform(post("/api/v1/testing/cases/TC-E1/versions")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"v1\",\"author\":\"zhangqm\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(1));
        mvc.perform(post("/api/v1/testing/cases/TC-E1/executions")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"EX-E1\",\"verdict\":\"PASSED\",\"executor\":\"zhangqm\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.caseVersion").value(1));
        mvc.perform(post("/api/v1/testing/cases/TC-E1/versions")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"note\":\"v2\",\"author\":\"lisi\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(2));
        mvc.perform(get("/api/v1/testing/cases/TC-E1/executions")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].caseVersion").value(1));
    }

    @Test
    @DisplayName("反例：被引用用例禁删（409）；未引用删除 204")
    void referencedCaseCannotBeDeleted() throws Exception {
        createCase("TC-R1");
        mvc.perform(post("/api/v1/testing/cases/TC-R1/executions")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"EX-R1\",\"verdict\":\"PASSED\",\"executor\":\"zhangqm\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/testing/cases/TC-R1/deletion")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("用例已被计划/执行引用，禁止删除"));
        // 未引用用例可删（删除＝归档，204）
        createCase("TC-R2");
        mvc.perform(post("/api/v1/testing/cases/TC-R2/deletion")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名探用例库）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/testing/cases"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("正反闭环（FR-M02 接口侧）：有会话但无 case 权限一律 403；无会话 401；有权限放行")
    void interfaceSidePermissionEnforced() throws Exception {
        // 正例：有 case:read 权限（qa-lead 全局角色）→ 放行
        mvc.perform(get("/api/v1/testing/cases").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk());

        // 反例核心①：有会话但无 case:read 权限 → 403 统一文案（禁匿名/禁无授权混为一谈）
        mvc.perform(get("/api/v1/testing/cases").header("Authorization", "Bearer " + lisi()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：写操作同样受 case:write 约束（lisi 无 case:write）
        mvc.perform(post("/api/v1/testing/cases")
                        .header("Authorization", "Bearer " + lisi())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"TC-NO-PERM\",\"title\":\"无权限新建\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }
}
