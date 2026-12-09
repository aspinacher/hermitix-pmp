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
class OrgControllerTest {
    @Autowired
    private MockMvc mvc;

    @Autowired
    private AuthController authController;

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
        return result.getResponse().getContentAsString().replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
    }

    private String zhang() throws Exception {
        return token("zhangqm", "Passw0rd-2026");
    }

    @BeforeEach
    void login() throws Exception {
        zhang();
    }

    @Test
    @DisplayName("正例：成员只见自己的项目（zhangqm 见 p1 不见 p2）")
    void memberSeesOwnProjectsOnly() throws Exception {
        mvc.perform(get("/api/v1/orgs/projects").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].code").value("p1"));
    }

    @Test
    @DisplayName("反例：非成员项目列表为空——与不存在不可区分（FR-M01 反例）")
    void nonMemberListIsEmptyAndIndistinguishable() throws Exception {
        mvc.perform(get("/api/v1/orgs/projects?org=retail").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
        // 不存在 org 同样 0——两条路径对调用方一致
        mvc.perform(get("/api/v1/orgs/projects?org=no-such").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
    }

    @Test
    @DisplayName("反例：非成员访问项目空间壳 404 同款（禁 403 区分泄露存在性）")
    void nonMemberSpaceNotFoundUniformly() throws Exception {
        mvc.perform(get("/api/v1/orgs/projects/p2").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("对象不存在"));
        mvc.perform(get("/api/v1/orgs/projects/no-such").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("对象不存在"));
    }

    @Test
    @DisplayName("正例：创建项目即成为负责人＋首个成员并可立即访问空间壳")
    void createAndEnterSpace() throws Exception {
        mvc.perform(post("/api/v1/orgs/projects")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orgCode\":\"hop\",\"code\":\"p-zx\",\"name\":\"专项测试\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.owner").value("zhangqm"));
        mvc.perform(get("/api/v1/orgs/projects/p-zx").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.owner").value("zhangqm"))
                .andExpect(jsonPath("$.members[0]").value("zhangqm"))
                // 成员明细：加入时间与在册状态的真源透出（2026-12-08 治理批）
                .andExpect(jsonPath("$.memberDetails[0].username").value("zhangqm"))
                .andExpect(jsonPath("$.memberDetails[0].joinedAt").isNotEmpty())
                .andExpect(jsonPath("$.memberDetails[0].active").value(true))
                // 项目内角色码（M02 真源，项目维度口径；2026-12-08 治理批）
                .andExpect(jsonPath("$.memberDetails[0].roleCodes").isArray());
    }

    @Test
    @DisplayName("正反闭环：添加成员即时可见→移出即时失效")
    void addThenRemoveMember() throws Exception {
        mvc.perform(post("/api/v1/orgs/projects/p1/members")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"lisi\",\"roleCode\":\"qa-member\"}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/orgs/projects/p1/members/lisi/leave")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isNoContent());
        // 移出后 lisi 不可见 p1（即时失效）
        mvc.perform(get("/api/v1/orgs/projects/p1").header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.members[0]").value("zhangqm"));
    }

    @Test
    @DisplayName("反例：重复添加成员 409（ALREADY_MEMBER）")
    void duplicateMemberConflict() throws Exception {
        mvc.perform(post("/api/v1/orgs/projects/p1/members")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"zhangqm\",\"roleCode\":\"qa-member\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("成员已在项目中"));
    }

    @Test
    @DisplayName("反例：最后一名负责人不能退出（LAST_OWNER_CANNOT_LEAVE→409）")
    void lastOwnerCannotLeave() throws Exception {
        mvc.perform(post("/api/v1/orgs/projects/p1/members/zhangqm/leave")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("最后一名负责人不能退出"));
    }

    @Test
    @DisplayName("反例：无会话一律 401（禁匿名裁剪探测）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/orgs/projects"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("正反闭环（真实缺陷修复）：移出成员撤销其在该项目的**实际**分配角色——不再残留权限")
    void leavingRevokesActualAssignedRole() throws Exception {
        // 该成员被分配 qa-lead（非硬编码的 PROJECT_MEMBER）
        accessController.accessSeed().addMemberRole("wangwu", "qa-lead", "p1");
        cn.hermitix.pmp.access.AuthorizationService authorization =
                new cn.hermitix.pmp.access.AuthorizationService(
                        accessController.accessSeed(), accessController.accessSeed(),
                        accessController.accessSeed());
        // 加入前：角色授权生效（项目级角色需带项目上下文判定——无上下文时 fail-closed）
        org.junit.jupiter.api.Assertions.assertTrue(
                authorization.authorize("wangwu", "case:read", "p1").allowed(),
                "加入前该角色在 p1 的授权应生效");

        // 经 org 域把 wangwu 加进 p1（触发 MemberRolePort.onMemberAdded 带项目维度）
        mvc.perform(post("/api/v1/orgs/projects/p1/members")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wangwu\",\"roleCode\":\"qa-lead\"}"))
                .andExpect(status().isCreated());

        // 移出（触发 onMemberRemoved：按项目撤销实际分配角色，不硬编码角色码）
        mvc.perform(post("/api/v1/orgs/projects/p1/members/wangwu/leave")
                        .header("Authorization", "Bearer " + zhang()))
                .andExpect(status().isNoContent());

        // 反例核心：移出后该角色权限**不得残留**（修复前硬编码撤销 PROJECT_MEMBER 会残留 qa-lead）
        org.junit.jupiter.api.Assertions.assertFalse(
                authorization.authorize("wangwu", "case:read", "p1").allowed(),
                "移出后该项目内的角色权限应失效（禁残留）");
    }

    @Test
    @DisplayName("正反闭环（FR-M02 接口侧）：组织写操作需 org:manage（无权限 403）；读仍走条目裁剪（非 403，200 空列表）")
    void interfaceSidePermissionEnforced() throws Exception {
        // 正例：有 org:manage（演示账号兼任平台管理员）→ 建项目放行
        mvc.perform(post("/api/v1/orgs/projects")
                        .header("Authorization", "Bearer " + zhang())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orgCode\":\"hop\",\"code\":\"p-perm\",\"name\":\"有权限建项目\"}"))
                .andExpect(status().isCreated());

        // 反例核心①：有会话但无 org:manage → 写操作 403 统一文案
        mvc.perform(post("/api/v1/orgs/projects")
                        .header("Authorization", "Bearer " + token("wangwu", "Passw0rd-2026"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"orgCode\":\"hop\",\"code\":\"p-no-perm\",\"name\":\"无权限建项目\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：加成员同受 org:manage 约束
        mvc.perform(post("/api/v1/orgs/projects/p1/members")
                        .header("Authorization", "Bearer " + token("wangwu", "Passw0rd-2026"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wangwu\",\"roleCode\":\"qa-lead\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 正例：读端点仍走**条目裁剪**（FR-M01）而非功能权限——非成员读列表得 200 空列表（禁误拦成 403）
        mvc.perform(get("/api/v1/orgs/projects")
                        .header("Authorization", "Bearer " + token("wangwu", "Passw0rd-2026")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
    }
}
