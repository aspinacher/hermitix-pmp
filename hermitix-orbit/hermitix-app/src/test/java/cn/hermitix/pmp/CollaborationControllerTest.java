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
class CollaborationControllerTest {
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

    /** 第三演示账号 wangwu：不持任何角色（协作域无权限被测主体）。 */
    private String tokenAs(String username) throws Exception {
        long counter = Instant.now().getEpochSecond() / 30;
        String secret = java.util.Base64.getEncoder().encodeToString("0123456789abcdef0123".getBytes());
        String code = new cn.hermitix.pmp.auth.TotpVerifier().codeAt(secret, counter);
        MvcResult result = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"Passw0rd-2026\",\"totp\":\"" + code + "\"}"))
                .andExpect(status().isOk())
                .andReturn();
        return "Bearer " + result.getResponse().getContentAsString()
                .replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
    }

    @Test
    @DisplayName("正反闭环（FR-M02 接口侧）：协作域按读/写权限点约束；导出亦拒绝；无权限者不得查他人工时报告")
    void interfaceSidePermissionEnforced() throws Exception {
        String h = auth();
        // 正例：有 collab:write（qa-lead）→ 建迭代放行 201
        mvc.perform(post("/api/v1/mgmt/collab/iterations").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"IT-PERM\",\"name\":\"有权限建迭代\"}"))
                .andExpect(status().isCreated());

        // 反例核心①：有会话但无 collab:write → 写 403 统一文案
        mvc.perform(post("/api/v1/mgmt/collab/iterations").header("Authorization", tokenAs("wangwu"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"IT-NO-PERM\",\"name\":\"无权限建迭代\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心②：无 collab:read → 读 403（进度端点）
        mvc.perform(get("/api/v1/mgmt/collab/iterations/IT-PERM/progress")
                        .header("Authorization", tokenAs("wangwu")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("无权限执行该操作"));

        // 反例核心③：**导出亦拒绝**（FR-M02「路由、按钮、接口和导出均拒绝」）
        mvc.perform(get("/api/v1/mgmt/collab/iterations/IT-PERM/board/export")
                        .header("Authorization", tokenAs("wangwu")))
                .andExpect(status().isForbidden());

        // 反例核心④：无权限者不得查**他人**工时报告（个人数据越权）
        mvc.perform(get("/api/v1/mgmt/collab/reports/by-person").param("person", "zhangqm")
                        .header("Authorization", tokenAs("wangwu")))
                .andExpect(status().isForbidden());
        // 正例：本人查本人报告放行 200
        mvc.perform(get("/api/v1/mgmt/collab/reports/by-person").param("person", "wangwu")
                        .header("Authorization", tokenAs("wangwu")))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("正反闭环：迭代→非法看板导入拒→合格导入→进度实算→工时登记")
    void fullLifecycle() throws Exception {
        String h = "Bearer " + token();
        mvc.perform(post("/api/v1/mgmt/collab/iterations").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"IT-T\",\"name\":\"迭代\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.stage").value("PLANNED"));
        // 非法看板导入拒（卡片标题空）
        mvc.perform(post("/api/v1/mgmt/collab/iterations/IT-T/board").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"id\":\"C-1\",\"title\":\"\",\"column\":\"TODO\"}]"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("非法看板导入")));
        // 合格导入
        mvc.perform(post("/api/v1/mgmt/collab/iterations/IT-T/board").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"id\":\"C-1\",\"title\":\"卡A\",\"column\":\"DONE\"},{\"id\":\"C-2\",\"title\":\"卡B\",\"column\":\"TODO\"}]"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(2));
        // 进度实算
        mvc.perform(get("/api/v1/mgmt/collab/iterations/IT-T/progress").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress").value(0.5));
        // 工时登记
        mvc.perform(post("/api/v1/mgmt/collab/iterations/IT-T/work-hours").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"W-T\",\"person\":\"zhangqm\",\"hours\":4}"))
                .andExpect(status().isCreated());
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
    @DisplayName("反例：无会话一律 401（禁匿名读进度）")
    void anonymousIsRejected() throws Exception {
        mvc.perform(get("/api/v1/mgmt/collab/iterations/IT-T/progress"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("正例：关联纪要→按会议反查；未关联 409")
    void minutesRoundTrip() throws Exception {
        String h = "Bearer " + token();
        mvc.perform(post("/api/v1/mgmt/collab/meetings/MEET-R/minutes").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"minutesDoc\":\"DOC-MIN-R\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/v1/mgmt/collab/meetings/MEET-R/minutes").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.minutesDoc").value("DOC-MIN-R"));
        mvc.perform(get("/api/v1/mgmt/collab/meetings/MEET-NO/minutes").header("Authorization", h))
                .andExpect(status().isConflict());
    }

    @Test
    @DisplayName("正例：看板导出 CSV 与页面明细同源（表头＋数据行）")
    void exportBoardCsv() throws Exception {
        String h = "Bearer " + token();
        MvcResult export = mvc.perform(get("/api/v1/mgmt/collab/iterations/IT-T/board/export").header("Authorization", h))
                .andExpect(status().isOk())
                .andReturn();
        String csv = export.getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertTrue(csv.startsWith("id,iteration,column,title"));
    }

    @Test
    @DisplayName("正反闭环：工作汇报登记→按迭代查询→按人查询；内容空拒")
    void workReportEndpoints() throws Exception {
        String h = "Bearer " + token();
        // 隔离纪律：自建迭代（方法间执行顺序不定）
        mvc.perform(post("/api/v1/mgmt/collab/iterations").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"IT-WR\",\"name\":\"汇报迭代\"}"))
                .andExpect(status().isCreated());
        // 内容空拒
        mvc.perform(post("/api/v1/mgmt/collab/iterations/IT-WR/reports").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"WR-E\",\"person\":\"zhangqm\",\"content\":\" \"}"))
                .andExpect(status().isConflict());
        // 登记
        mvc.perform(post("/api/v1/mgmt/collab/iterations/IT-WR/reports").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"WR-T\",\"person\":\"zhangqm\",\"content\":\"完成冒烟\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.person").value("zhangqm"));
        // 按迭代查询
        mvc.perform(get("/api/v1/mgmt/collab/iterations/IT-WR/reports").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(org.hamcrest.Matchers.greaterThan(0)));
        // 按人查询
        mvc.perform(get("/api/v1/mgmt/collab/reports/by-person?person=zhangqm").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(org.hamcrest.Matchers.greaterThan(0)));
    }

    @Test
    @DisplayName("正反闭环：便签登记→内容空拒→列表→置顶翻转")
    void stickyEndpoints() throws Exception {
        String h = "Bearer " + token();
        // 隔离纪律：自建迭代
        mvc.perform(post("/api/v1/mgmt/collab/iterations").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"IT-SK\",\"name\":\"便签迭代\"}"))
                .andExpect(status().isCreated());
        // 登记
        mvc.perform(post("/api/v1/mgmt/collab/iterations/IT-SK/stickies").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"SK-T\",\"content\":\"随手记\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.pinned").value(false));
        // 内容空拒
        mvc.perform(post("/api/v1/mgmt/collab/iterations/IT-SK/stickies").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"SK-E\",\"content\":\" \"}"))
                .andExpect(status().isConflict());
        // 列表
        mvc.perform(get("/api/v1/mgmt/collab/iterations/IT-SK/stickies").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1));
        // 置顶翻转
        mvc.perform(post("/api/v1/mgmt/collab/stickies/SK-T/pin").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pinned").value(true));
    }

    @Test
    @DisplayName("API 集成冒烟：迭代→看板→进度→纪要→便签→工时→汇报→导出全链（API 层八步）")
    void fullChainApiSmoke() throws Exception {
        String h = "Bearer " + token();
        // ① 迭代
        mvc.perform(post("/api/v1/mgmt/collab/iterations").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"IT-API\",\"name\":\"API 冒烟\"}"))
                .andExpect(status().isCreated());
        // ② 看板导入
        mvc.perform(post("/api/v1/mgmt/collab/iterations/IT-API/board").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[{\"id\":\"C-A\",\"title\":\"卡A\",\"column\":\"DONE\"},{\"id\":\"C-B\",\"title\":\"卡B\",\"column\":\"TODO\"}]"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.imported").value(2));
        // ③ 进度实算
        mvc.perform(get("/api/v1/mgmt/collab/iterations/IT-API/progress").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress").value(0.5));
        // ④ 纪要关联＋反查
        mvc.perform(post("/api/v1/mgmt/collab/meetings/MEET-API/minutes").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"minutesDoc\":\"DOC-API\"}"))
                .andExpect(status().isCreated());
        mvc.perform(get("/api/v1/mgmt/collab/meetings/MEET-API/minutes").header("Authorization", h))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.minutesDoc").value("DOC-API"));
        // ⑤ 便签
        mvc.perform(post("/api/v1/mgmt/collab/iterations/IT-API/stickies").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"SK-API\",\"content\":\"便签\"}"))
                .andExpect(status().isCreated());
        // ⑥ 工时
        mvc.perform(post("/api/v1/mgmt/collab/iterations/IT-API/work-hours").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"W-API\",\"person\":\"zhangqm\",\"hours\":8}"))
                .andExpect(status().isCreated());
        // ⑦ 汇报
        mvc.perform(post("/api/v1/mgmt/collab/iterations/IT-API/reports").header("Authorization", h)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"WR-API\",\"person\":\"zhangqm\",\"content\":\"API 冒烟汇报\"}"))
                .andExpect(status().isCreated());
        // ⑧ 导出（表头＋2 卡）
        MvcResult export = mvc.perform(get("/api/v1/mgmt/collab/iterations/IT-API/board/export").header("Authorization", h))
                .andExpect(status().isOk())
                .andReturn();
        String csv = export.getResponse().getContentAsString();
        org.junit.jupiter.api.Assertions.assertTrue(csv.contains("C-A") && csv.contains("C-B"));
    }
}
