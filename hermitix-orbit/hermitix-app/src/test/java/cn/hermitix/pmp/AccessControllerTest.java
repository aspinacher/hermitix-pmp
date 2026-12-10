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
class AccessControllerTest {
    @Autowired
    private MockMvc mvc;

    @Autowired
    private AuthController authController;

    @Autowired
    private AccessController accessController;

    private String token;

    @BeforeEach
    void login() throws Exception {
        long counter = Instant.now().getEpochSecond() / 30;
        // 演示账号 zhangqm 的 TOTP 密钥与 AuthController 种子一致
        String secret = java.util.Base64.getEncoder().encodeToString("0123456789abcdef0123".getBytes());
        String code = new cn.hermitix.pmp.auth.TotpVerifier().codeAt(secret, counter);
        MvcResult result = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"zhangqm\",\"password\":\"Passw0rd-2026\",\"totp\":\""
                                + code + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        String body = result.getResponse().getContentAsString();
        token = body.replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
    }

    @Test
    @DisplayName("正例：权限点目录只读可检索")
    void catalogSearchable() throws Exception {
        mvc.perform(get("/api/v1/access/catalog"))
                .andExpect(status().isOk())
                // 目录随全部 20 域接入（缺陷/计划/发布/协作/审计/制品/知识/需求/立项/评审/精准/追踪/运维/混沌/数据工厂/性能/UI/安全/用例评审/自动化/挡板/交付投递/布局/通知/访问策略/调度/组合/开放集成/开放API）＋审批可见性扩展为 67 项（2026-12-08 治理批：case:read/write＋defect:read/write＋plan:read/write＋release:read/write＋collab:read/write＋artifact:read/write/download＋knowledge:read/write/share＋requirement:read/write/review＋charter:read/write/stakeholder＋review:read/write/decide＋precision:read/write/adopt＋trace:read/write＋ops:read/write＋chaos:read/write＋datafactory:read/write＋performance:read/write＋uitest:read/write＋security:read/write＋audit:read/purge＋approval:read＋report:export＋org:manage）
                .andExpect(jsonPath("$.total").value(67));
        // 组合/开放集成/开放API权限点可按完整权限点码精确定位（目录检索为子串匹配）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "portfolio:read"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("portfolio:read"));
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "openintegration:write"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("openintegration:write"));
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "openapi:export"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("openapi:export"));
        // 访问策略/调度权限点可按完整权限点码精确定位（目录检索为子串匹配）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "accesspolicy:write"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("accesspolicy:write"));
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "scheduler:write"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("scheduler:write"));
        // 交付投递/布局/通知权限点可按完整权限点码精确定位（目录检索为子串匹配）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "delivery:write"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("delivery:write"));
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "layout:write"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("layout:write"));
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "notification:write"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("notification:write"));
        // 用例评审/自动化/挡板权限点可按完整权限点码精确定位（目录检索为子串匹配）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "casereview:decide"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("casereview:decide"));
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "automation:write"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("automation:write"));
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "stub:write"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("stub:write"));
        // 性能/UI/安全权限点可按完整权限点码精确定位（目录检索为子串匹配）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "performance:write"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("performance:write"));
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "uitest:read"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("uitest:read"));
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "security:write"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("security:write"));
        // 数据工厂权限点可按完整权限点码精确定位（目录检索为子串匹配）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "datafactory:write"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("datafactory:write"));
        // 混沌域权限点可按完整权限点码精确定位（目录检索为子串匹配）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "chaos:write"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("chaos:write"));
        // 运维域权限点可按完整权限点码精确定位（目录检索为子串匹配）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "ops:read"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("ops:read"));
        // 追溯域权限点可按完整权限点码精确定位（目录检索为子串匹配）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "trace:read"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("trace:read"));
        // 精准域权限点可按完整权限点码精确定位（目录检索为子串匹配）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "precision:adopt"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("precision:adopt"));
        // 评审域权限点可检索（目录检索为**子串**匹配）：keyword=review:decide 会命中
        // review:decide 与 casereview:decide 两条（后者包含前者为子串，判据⑨实例），命中数为 2
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "review:decide"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        // 立项域权限点可按模块命名空间检索（目录按域分组口径）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "charter"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3));
        // 需求域权限点可按模块命名空间检索（目录按域分组口径）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "requirement"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3));
        // 知识域权限点可按模块命名空间检索（目录按域分组口径）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "knowledge"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3));
        // 制品域权限点可按模块命名空间检索（目录按域分组口径）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "artifact"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3));
        // 审计域权限点可按模块命名空间检索（目录按域分组口径）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "audit"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        // 协作域权限点可按模块命名空间检索（目录按域分组口径）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "collab"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        // 发布域权限点可按模块命名空间检索（目录按域分组口径）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "release"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        // 计划域权限点可按模块命名空间检索（目录按域分组口径）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "plan"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        // 缺陷域权限点可按模块命名空间检索（目录按域分组口径）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "defect"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
        // keyword=export 命中 report:export 与 openapi:export 两条（判据⑨实例三：子串连带命中）
        mvc.perform(get("/api/v1/access/catalog").param("keyword", "export"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
    }

    @Test
    @DisplayName("正例：我的权限自证视图与目录一致（FR-M02 验收点①）")
    void myPermissionsConsistent() throws Exception {
        mvc.perform(get("/api/v1/access/my-permissions").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.consistentWithCatalog").value(true))
                .andExpect(jsonPath("$.items[0].permission").isString());
    }

    @Test
    @DisplayName("反例：无会话查我的权限返回 401（禁匿名自证）")
    void myPermissionsRequiresSession() throws Exception {
        mvc.perform(get("/api/v1/access/my-permissions"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("正例：已授权判定放行并带数据范围标签")
    void authorizeGranted() throws Exception {
        mvc.perform(post("/api/v1/access/authorize")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"permission\":\"case:read\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(true))
                .andExpect(jsonPath("$.scope").value("项目"));
    }

    @Test
    @DisplayName("反例：无权限判定 403＋统一消息（与无会话/权限不存在同款，禁探活）")
    void authorizeDeniedUniformly() throws Exception {
        String expected = "无权限执行该操作";
        mvc.perform(post("/api/v1/access/authorize")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"permission\":\"report:export\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(expected));
        mvc.perform(post("/api/v1/access/authorize")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"permission\":\"no:such\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(expected))
                .andExpect(jsonPath("$.scope").doesNotExist());
        // fail-closed：无会话同样 403 同款消息
        mvc.perform(post("/api/v1/access/authorize")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"permission\":\"case:read\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(expected));
    }
}
