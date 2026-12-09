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
class CharterControllerTest {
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
    @DisplayName("正反闭环（FR-M02 接口侧＋FR-M06 立项）：查看需 charter:read；维护需 charter:write；干系人影响引用需 charter:stakeholder")
    void permissionEnforced() throws Exception {
        // 正例：有 charter:read → 立项单列表放行 200
        mvc.perform(get("/api/v1/mgmt/charters").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk());

        // 反例核心①：无 charter:read → 查看立项单 403
        mvc.perform(get("/api/v1/mgmt/charters")
                        .header("Authorization", "Bearer " + wangwu()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无 charter:write → 新建立项单 403（带最小 body）
        mvc.perform(post("/api/v1/mgmt/charters")
                        .header("Authorization", "Bearer " + wangwu())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心③：无 charter:stakeholder → 登记干系人影响引用 403（个人数据独立授权）
        mvc.perform(post("/api/v1/mgmt/stakeholders/SH-NO-PERM/references")
                        .header("Authorization", "Bearer " + wangwu())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));
    }


    @BeforeEach
    void login() throws Exception {
        zhang();
    }

    @Test
    @DisplayName("正例：立项单列表含种子（CH-01 ACTIVATED/CH-02 DRAFT）")
    void chartersListed() throws Exception {
        mvc.perform(get("/api/v1/mgmt/charters").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));
    }

    @Test
    @DisplayName("反例：非法跃迁 409（CH-02 DRAFT→CLOSED 直跃拒）")
    void illegalTransitionConflict() throws Exception {
        mvc.perform(post("/api/v1/mgmt/charters/CH-02/transitions")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target\":\"CLOSED\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("状态流转不被允许"));
        mvc.perform(post("/api/v1/mgmt/charters/CH-02/transitions")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target\":\"ACTIVATED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("已激活"));
    }

    @Test
    @DisplayName("反例：草稿态挂需求 409；激活后可挂")
    void attachRequiresActivated() throws Exception {
        mvc.perform(post("/api/v1/mgmt/charters/CH-02/requirements/FR-M06")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("立项单未激活，禁止挂需求"));
        mvc.perform(post("/api/v1/mgmt/charters/CH-01/requirements/FR-M06")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("正例：里程碑列表（金额字段透出）")
    void milestonesListed() throws Exception {
        mvc.perform(get("/api/v1/mgmt/charters/CH-01/milestones")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].name").value("需求基线"));
    }

    @Test
    @DisplayName("正反闭环：干系人添加→登记引用→移除 409（被引用禁删）")
    void stakeholderReferenceBlocksRemoval() throws Exception {
        mvc.perform(post("/api/v1/mgmt/charters/CH-01/stakeholders")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"SH-T\",\"name\":\"测试代表\",\"role\":\"参与人\",\"influence\":\"LOW\",\"channel\":\"im\",\"notifyEnabled\":true}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/mgmt/stakeholders/SH-T/references")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"referencer\":\"NOTICE-01\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/mgmt/stakeholders/SH-T/removal")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("干系人已被通知/验收引用，禁止移除"));
        // 列表仍可见（禁物理抹除）
        mvc.perform(get("/api/v1/mgmt/charters/CH-01/stakeholders")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id=='SH-T')].referenced").value(true));
    }

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名探立项单）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/mgmt/charters"))
                .andExpect(status().isUnauthorized());
    }
}
