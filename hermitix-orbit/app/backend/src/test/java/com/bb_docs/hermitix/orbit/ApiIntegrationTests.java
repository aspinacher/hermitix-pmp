package com.bb_docs.hermitix.orbit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 插件全量黑盒集成 · **内核 / 项目 / 看板 / 缺陷**面（基座见 {@link ApiIntegrationBase}）：
 * 集合级接口探活、平台与项目资源的建读改删、性能场景生命周期、内核项目级路由（迭代 / 成员 / 项目角色）。
 *
 * @author aspinacher
 * @since 2026-10-14
 */
class ApiIntegrationTests extends ApiIntegrationBase {

    @BeforeAll
    static void startServer() throws Exception {
        boot();
    }

    @AfterAll
    static void stopServer() throws Exception {
        shutdown();
    }

    @Test
    void openApiContractIsExported() throws Exception {
        HttpResponse<String> response = send("GET", "/api/v1/system/openapi.json", null);
        assertEquals(200, response.statusCode());
        Map<String, Object> doc = json(response);   // 原始 OpenAPI（**不套平台信封**）
        assertEquals("3.0.3", doc.get("openapi"));
        @SuppressWarnings("unchecked")
        Map<String, Object> paths = (Map<String, Object>) doc.get("paths");
        assertFalse(paths.isEmpty());
        assertTrue(paths.containsKey("/api/v1/projects/{projectSlug}/{workType}/defects"),
                "导出的契约应含真实业务路由");
    }

    @Test
    void platformCollectionEndpointsRespond() throws Exception {
        for (String path : PLATFORM_GETS) {
            assertOk("GET", path, null);
        }
    }

    @Test
    void projectCollectionEndpointsRespond() throws Exception {
        for (String path : PROJECT_GETS) {
            assertOk("GET", F + path, null);
        }
    }

    @Test
    void createsPlatformResources() throws Exception {
        create("POST", "/api/v1/roles", map("code", "IT_ROLE_A", "name", "集成角色"));
        create("POST", "/api/v1/departments", map("name", "集成部门A"));
        create("POST", "/api/v1/users",
                map("username", "it-user", "password", "It@123456", "nickname", "集成用户", "roles", List.of()));
        long mockInstance = create("POST", "/api/v1/mock-instances",
                map("name", "集成挡板A", "systemCode", "pay", "httpPort", 11901, "nodeId", 1));
        create("POST", "/api/v1/mock-instances/" + mockInstance + "/rules",
                map("name", "查询", "method", "GET", "path", "/api/q", "respStatus", 200, "respBody", "{}"));
        create("POST", "/api/v1/defect-categories", map("workType", "functional", "name", "集成分类A"));
        create("POST", "/api/v1/notification-channels",
                map("name", "集成渠道A", "type", "EMAIL", "enabled", true, "config", map("to", List.of("a@b.c"))));
        create("POST", "/api/v1/ops/resources/machines",
                map("name", "集成机器A", "spec", map("deviceType", "平台本机", "address", "127.0.0.1", "status", "ONLINE")));
        create("POST", "/api/v1/ops/resources/actiontemplates",
                map("name", "集成动作A", "spec", map("kind", "COMMAND", "command", "echo hi", "interpreter", "SHELL")));
    }

    @Test
    void createsProjectResources() throws Exception {
        create("POST", F + "/docs", map("title", "集成文档", "content", "正文"));
        create("POST", F + "/defects", map("title", "集成缺陷", "severity", "P2", "priority", "MEDIUM"));
        create("POST", F + "/cases",
                map("name", "集成用例", "module", "用户中心", "caseType", "API_TEST", "tags", List.of("冒烟")));
        create("POST", F + "/plans", map("name", "集成计划", "environment", "test"));
        create("POST", F + "/scripts", map("name", "集成脚本"));
        create("POST", F + "/fecases", map("name", "集成前端用例"));
        create("POST", F + "/seccases", map("name", "集成安全用例"));
        create("POST", F + "/scenarios", map("name", "集成场景"));

        long lane = create("POST", F + "/lanes", map("name", "待办"));
        create("POST", F + "/todos", map("laneId", lane, "title", "集成卡片"));
        create("POST", F + "/notes", map("content", "便签正文"));
        create("POST", F + "/meetings", map("title", "集成会议"));
        create("POST", F + "/schedules", map("title", "集成日程", "startDate", "2026-10-14"));
    }

    @Test
    void detailUpdateDeleteFlows() throws Exception {
        // 缺陷：详情 → 可流转目标 → 编辑 → 流转 → 外部链接回读 → 删
        long defect = create("POST", F + "/defects", map("title", "D1", "severity", "P2", "priority", "MEDIUM"));
        assertOk("GET", F + "/defects/" + defect, null);
        assertOk("GET", F + "/defects/" + defect + "/transitions", null);
        assertOk("PUT", F + "/defects/" + defect, map("title", "D1-改", "severity", "P1", "priority", "HIGH"));
        assertOk("POST", F + "/defects/" + defect + "/transition",
                map("targetStatus", "ASSIGNED", "comment", "指派给张三"));
        assertOk("GET", F + "/defects/" + defect + "/external", null);
        assertOk("DELETE", F + "/defects/" + defect, null);

        // 文档：详情 → 编辑 → 分享读 → 删
        long doc = create("POST", F + "/docs", map("title", "集成文档", "content", "正文"));
        assertOk("GET", F + "/docs/" + doc, null);
        assertOk("PUT", F + "/docs/" + doc, map("title", "集成文档-改", "content", "正文2"));
        assertOk("GET", F + "/docs/" + doc + "/share", null);
        assertOk("DELETE", F + "/docs/" + doc, null);

        // 用例：详情 → 改（版本自增）→ 删
        long testcase = create("POST", F + "/cases",
                map("name", "集成用例", "module", "用户中心", "caseType", "API_TEST", "tags", List.of("冒烟")));
        assertOk("GET", F + "/cases/" + testcase, null);
        assertOk("PUT", F + "/cases/" + testcase,
                map("name", "集成用例-改", "module", "用户中心", "caseType", "API_TEST", "tags", List.of("冒烟")));
        assertOk("DELETE", F + "/cases/" + testcase, null);

        // 计划：详情 → 改 → 外部 hook 读/开 → 触发执行 → 删
        long plan = create("POST", F + "/plans", map("name", "集成计划", "environment", "test"));
        assertOk("GET", F + "/plans/" + plan, null);
        assertOk("PUT", F + "/plans/" + plan, map("name", "集成计划-改", "environment", "test"));
        assertOk("GET", F + "/plans/" + plan + "/hook", null);
        assertOk("PUT", F + "/plans/" + plan + "/hook", map("enabled", true));
        assertOk("POST", F + "/plans/" + plan + "/execute", map("triggerType", "MANUAL"));
        assertOk("DELETE", F + "/plans/" + plan, null);

        // 看板：阶段 → 卡片 → 详情扩展（评论 / 工时 / 活动）→ 移动 → 删
        long lane = create("POST", F + "/lanes", map("name", "待办"));
        long todo = create("POST", F + "/todos", map("laneId", lane, "title", "集成卡片"));
        assertOk("PUT", F + "/todos/" + todo, map("title", "集成卡片-改", "priority", "HIGH"));
        assertOk("POST", F + "/todos/" + todo + "/comments", map("content", "评论 @admin"));
        assertOk("GET", F + "/todos/" + todo + "/comments", null);
        assertOk("POST", F + "/todos/" + todo + "/worklogs", map("hours", 2));
        assertOk("GET", F + "/todos/" + todo + "/worklogs", null);
        assertOk("GET", F + "/todos/" + todo + "/activity", null);
        assertOk("PATCH", F + "/todos/" + todo + "/move", map("laneId", lane, "rank", 2048));
        assertOk("DELETE", F + "/todos/" + todo, null);
        assertOk("PUT", F + "/lanes/" + lane, map("name", "待办-改"));
        assertOk("DELETE", F + "/lanes/" + lane, null);

        // 会议：纪要读写 → 编辑 → 删
        long meeting = create("POST", F + "/meetings", map("title", "集成会议"));
        assertOk("GET", F + "/meetings/" + meeting + "/minutes", null);
        assertOk("PUT", F + "/meetings/" + meeting + "/minutes", map("content", "会议纪要"));
        assertOk("PUT", F + "/meetings/" + meeting, map("title", "集成会议-改"));
        assertOk("DELETE", F + "/meetings/" + meeting, null);

        // 便签：编辑 → 删
        long note = create("POST", F + "/notes", map("content", "便签正文"));
        assertOk("PUT", F + "/notes/" + note, map("content", "便签正文-改"));
        assertOk("DELETE", F + "/notes/" + note, null);

        // 挡板：实例 / 规则 的改删
        long instance2 = create("POST", "/api/v1/mock-instances", map("name", "集成挡板B", "httpPort", 11902, "nodeId", 1));
        assertOk("PUT", "/api/v1/mock-instances/" + instance2,
                map("name", "集成挡板B-改", "httpPort", 11902, "nodeId", 1));
        long rule2 = create("POST", "/api/v1/mock-instances/" + instance2 + "/rules",
                map("name", "集成规则", "path", "/api/q"));
        assertOk("PUT", "/api/v1/mock-instances/" + instance2 + "/rules/" + rule2,
                map("name", "集成规则-改", "path", "/api/q2"));
        assertOk("DELETE", "/api/v1/mock-instances/" + instance2 + "/rules/" + rule2, null);
        assertOk("DELETE", "/api/v1/mock-instances/" + instance2, null);

        // 通知渠道：详情 → 改 → 测试 → 删
        long channel = create("POST", "/api/v1/notification-channels",
                map("name", "集成渠道", "type", "EMAIL", "enabled", true,
                        "config", map("to", List.of("qa@example.com"))));
        assertOk("GET", "/api/v1/notification-channels/" + channel, null);
        assertOk("PUT", "/api/v1/notification-channels/" + channel,
                map("name", "集成渠道-改", "type", "EMAIL", "enabled", true));
        assertOk("POST", "/api/v1/notification-channels/" + channel + "/test", map());
        assertOk("DELETE", "/api/v1/notification-channels/" + channel, null);

        // 缺陷类型字典：改 → 删
        long category = create("POST", "/api/v1/defect-categories", map("workType", "functional", "name", "集成分类2"));
        assertOk("PUT", "/api/v1/defect-categories/" + category, map("name", "集成分类2-改"));
        assertOk("DELETE", "/api/v1/defect-categories/" + category, null);

        // 运维：机器 / 动作的改删（2026-10-17 重构后的新模型）
        create("POST", "/api/v1/ops/resources/machines",
                map("name", "集成本机器", "spec", map("deviceType", "平台本机", "address", "127.0.0.1", "status", "ONLINE")));
        assertOk("PATCH", "/api/v1/ops/resources/machines/集成本机器",
                map("spec", map("deviceType", "平台本机", "address", "127.0.0.1", "status", "ONLINE")));
        assertOk("DELETE", "/api/v1/ops/resources/machines/集成本机器", null);
        create("POST", "/api/v1/ops/resources/actiontemplates",
                map("name", "集成本动作", "spec", map("kind", "COMMAND", "command", "echo hi", "interpreter", "SHELL")));
        assertOk("PATCH", "/api/v1/ops/resources/actiontemplates/集成本动作",
                map("spec", map("kind", "COMMAND", "command", "echo hi", "interpreter", "SHELL")));
        assertOk("DELETE", "/api/v1/ops/resources/actiontemplates/集成本动作", null);

        // 组织：角色（授权点）→ 删；部门 改删；用户 改删
        long role = create("POST", "/api/v1/roles", map("code", "IT_ROLE2", "name", "集成角色"));
        assertOk("POST", "/api/v1/roles/" + role + "/permissions", map("permissionCodes", List.of("mock:view")));
        assertOk("DELETE", "/api/v1/roles/" + role, null);
        long department = create("POST", "/api/v1/departments", map("name", "集成部门2"));
        assertOk("PUT", "/api/v1/departments/" + department, map("name", "集成部门2-改"));
        assertOk("DELETE", "/api/v1/departments/" + department, null);
        long user = create("POST", "/api/v1/users",
                map("username", "it-user2", "password", "It@123456", "nickname", "集成用户", "roles", List.of()));
        assertOk("PUT", "/api/v1/users/" + user, map("nickname", "集成用户-改", "roles", List.of()));
        assertOk("DELETE", "/api/v1/users/" + user, null);
    }

    @Test
    void defectErrorContractsUseHttp409AndStableErrorCodes() throws Exception {
        long defect = create("POST", F + "/defects", map("title", "409 契约", "steps", "复现"));

        HttpResponse<String> illegal = send("POST", F + "/defects/" + defect + "/transition",
                map("targetStatus", "CLOSED"));
        assertEquals(409, illegal.statusCode(), illegal.body());
        assertEquals(1005, json(illegal).get("code"));
        assertEquals("M11_STATE_ILLEGAL", json(illegal).get("errorCode"));

        HttpResponse<String> missingConfig = send("POST", F + "/defects/" + defect + "/external", map());
        assertEquals(409, missingConfig.statusCode(), missingConfig.body());
        assertEquals(1005, json(missingConfig).get("code"));
        assertEquals("M11_EXTERNAL_CONFIG_MISSING", json(missingConfig).get("errorCode"));
    }

    @Test
    void caseConversionUsesRealUploadTokenAndReturnsDefectId() throws Exception {
        long testCase = create("POST", F + "/cases",
                map("name", "转换来源用例", "description", "来源说明", "steps", "来源步骤"));
        HttpResponse<String> uploaded = sendMultipart("/api/v1/me/uploads", "convert.log",
                "conversion attachment".getBytes(StandardCharsets.UTF_8), map());
        assertEquals(0, json(uploaded).get("code"), uploaded.body());
        String uploadToken = String.valueOf(data(uploaded).get("token"));

        HttpResponse<String> converted = send("POST", F + "/cases/" + testCase + "/defects",
                map("assignee", "bob", "attachments", List.of(uploadToken)));
        assertEquals(0, json(converted).get("code"), converted.body());
        long defect = ((Number) data(converted).get("id")).longValue();
        assertEquals("NEW", data(converted).get("status"));
        assertEquals("转换来源用例", data(send("GET", F + "/defects/" + defect, null)).get("title"));
        List<Map<String, Object>> attachments = dataList(send("GET", F + "/defects/" + defect + "/attachments", null));
        assertEquals(1, attachments.size());
        assertEquals(uploadToken, attachments.get(0).get("token"));
        assertEquals("convert.log", attachments.get(0).get("filename"));
    }

    @Test
    void perfAndSpecLifecycles() throws Exception {
        // 性能场景：详情 + 各子资源读 → 改 → 删
        long scenario = create("POST", F + "/scenarios", map("name", "集成本场景"));
        for (String sub : List.of("", "/script-tree", "/thread-groups", "/advanced", "/group-pressures",
                "/run-config", "/env", "/script", "/files", "/script-checklist")) {
            assertOk("GET", F + "/scenarios/" + scenario + sub, null);
        }
        assertOk("PUT", F + "/scenarios/" + scenario, map("name", "集成本场景-改"));
        assertOk("DELETE", F + "/scenarios/" + scenario, null);

        // 资源池：建 → 改 → 删（S-245：池合并〔S-215/P5b〕后池走 ops 单源；
        // domains=[PERF] ⇒ 成员是执行机，mode/strategy 随池 CRUD 一条 API 写全）
        long pool = create("POST", "/api/v1/ops/pools", map("name", "集成本资源池",
                "domains", List.of("PERF"), "nodeIds", List.of()));
        assertOk("PUT", "/api/v1/ops/pools/" + pool, map("name", "集成本资源池-改",
                "domains", List.of("PERF"), "nodeIds", List.of()));
        assertOk("DELETE", "/api/v1/ops/pools/" + pool, null);

        // 执行编排：建（需至少一个场景步骤）→ 详情 → 删
        long planScenario = create("POST", F + "/scenarios", map("name", "集成本编排场景"));
        long plan = create("POST", F + "/perf-plans",
                map("name", "集成本编排", "triggerType", "MANUAL",
                        "scenes", List.of(map("scenarioId", planScenario))));
        assertOk("GET", F + "/perf-plans/" + plan, null);
        assertOk("DELETE", F + "/perf-plans/" + plan, null);
        assertOk("DELETE", F + "/scenarios/" + planScenario, null);

        // 类型用例（前端 / 安全 / 自动化）：详情 → 删
        for (String kind : List.of("fecases", "seccases", "scripts")) {
            long id = create("POST", F + "/" + kind, map("name", "集成本-" + kind));
            assertOk("GET", F + "/" + kind + "/" + id, null);
            assertOk("DELETE", F + "/" + kind + "/" + id, null);
        }
    }

    @Test
    void opsAndMiscLifecycles() throws Exception {
        // 运维（2026-10-17 重构后的新模型）：机器 nodes → 动作 actions → 编排 pipelines
        // 一条链路跑完即删。旧「主机 / 机器组 / 检查项 / 工具」四个域已并入 node / action。
        long machine = create("POST", "/api/v1/ops/resources/machines",
                map("name", "集成本机器", "spec", map("deviceType", "平台本机", "address", "127.0.0.1", "status", "ONLINE", "localExec", true)));

        long action = create("POST", "/api/v1/ops/resources/actiontemplates",
                map("name", "集成本动作", "spec", map("kind", "COMMAND", "command", "echo ok", "interpreter", "SHELL")));

        create("POST", "/api/v1/ops/resources/pipelines", map("name", "集成本编排", "spec", map("steps",
                List.of(Map.of("seq", 1, "actionId", action, "nodeId", machine, "timeoutSec", 30)))));
        assertOk("DELETE", "/api/v1/ops/resources/pipelines/集成本编排", null);
        assertOk("DELETE", "/api/v1/ops/resources/actiontemplates/集成本动作", null);
        assertOk("DELETE", "/api/v1/ops/resources/machines/集成本机器", null);

        // 工作汇报：建 → 改 → 删
        long log = create("POST", F + "/worklogs", map("kind", "WEEKLY", "period", "2026-W42", "title", "集成本周报"));
        assertOk("PUT", F + "/worklogs/" + log,
                map("kind", "WEEKLY", "period", "2026-W42", "title", "集成本周报-改"));
        assertOk("DELETE", F + "/worklogs/" + log, null);

        // 问题分析规则：建 → 改 → 删
        long rule = create("POST", "/api/v1/diag-rules", map("name", "集成本规则", "keywords", "timeout"));
        assertOk("PUT", "/api/v1/diag-rules/" + rule, map("name", "集成本规则-改", "keywords", "timeout"));
        assertOk("DELETE", "/api/v1/diag-rules/" + rule, null);
    }

    @Test
    void perfDeeperAndKernelProjectRoutes() throws Exception {
        // 性能场景：子资源写入 + 解析/调试
        long scenario = create("POST", F + "/scenarios", map("name", "集成本深场景"));
        assertOk("PUT", F + "/scenarios/" + scenario + "/advanced", map("logLevel", "DEBUG"));
        assertOk("PUT", F + "/scenarios/" + scenario + "/group-pressures", map("groups", List.of()));
        assertOk("PUT", F + "/scenarios/" + scenario + "/run-config", map("mode", "SINGLE"));
        String jmx = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<jmeterTestPlan version=\"1.2\"><hashTree><TestPlan testname=\"t\"><hashTree>"
                + "<ThreadGroup testname=\"组1\"><stringProp name=\"ThreadGroup.num_threads\">1</stringProp>"
                + "</ThreadGroup><hashTree/></hashTree></TestPlan></hashTree></jmeterTestPlan>";
        assertOk("PUT", F + "/scenarios/" + scenario + "/script", map("content", jmx, "filename", "s.jmx"));
        assertOk("POST", F + "/scenarios/" + scenario + "/parse-jmx", map());
        assertOk("POST", F + "/scenarios/" + scenario + "/debug-script", map());
        assertOk("DELETE", F + "/scenarios/" + scenario, null);

        // 内核「项目级」路由：迭代 / 项目角色
        String project = "/api/v1/projects/pay";
        long iteration = create("POST", project + "/iterations", map("name", "集成本迭代"));
        assertOk("PUT", project + "/iterations/" + iteration, map("name", "集成本迭代-改"));
        assertOk("DELETE", project + "/iterations/" + iteration, null);

        long projectRole = create("POST", "/api/v1/project-roles", map("code", "IT_PROJ_ROLE", "name", "集成项目角色"));
        assertOk("DELETE", "/api/v1/project-roles/" + projectRole, null);
    }

    @Test
    void boardDeeperFlows() throws Exception {
        long lane = create("POST", F + "/lanes", map("name", "集成本深阶段"));
        long todo = create("POST", F + "/todos", map("laneId", lane, "title", "集成本深卡片"));

        // Webhook：建 → 改 → 删
        long hook = create("POST", F + "/webhooks",
                map("url", "http://example.com/hook", "enabled", true));
        assertOk("PUT", F + "/webhooks/" + hook, map("url", "http://example.com/hook2", "enabled", true));
        assertOk("DELETE", F + "/webhooks/" + hook, null);

        // 便签：建 → 落点 → 打标签 → 删 → 恢复 → 删
        long note = create("POST", F + "/notes", map("content", "集成本深便签"));
        assertOk("PUT", F + "/notes/" + note + "/position", map("x", 10, "y", 20));
        assertOk("PUT", F + "/notes/" + note + "/tag", map("tags", List.of("a")));
        assertOk("DELETE", F + "/notes/" + note, null);
        assertOk("POST", F + "/notes/" + note + "/restore", map());
        assertOk("DELETE", F + "/notes/" + note, null);

        // 便签墙画布：建 → 改名 → 落笔 → 读笔 → 删
        long canvas = create("POST", F + "/canvases", map("name", "集成本深画布"));
        assertOk("PUT", F + "/canvases/" + canvas, map("name", "集成本深画布-改"));
        assertOk("PUT", F + "/canvases/" + canvas + "/strokes", map("strokes", List.of()));
        assertOk("GET", F + "/canvases/" + canvas + "/strokes", null);
        assertOk("DELETE", F + "/canvases/" + canvas, null);

        assertOk("DELETE", F + "/todos/" + todo, null);
        assertOk("DELETE", F + "/lanes/" + lane, null);
    }

    @Test
    void kernelProjectMemberAndRoleRoutes() throws Exception {
        String project = "/api/v1/projects/pay";
        long user = create("POST", "/api/v1/users",
                map("username", "it-member", "password", "It@123456", "nickname", "集成成员", "roles", List.of()));
        assertOk("POST", project + "/members", map("userId", user, "projectRole", "CONTRIBUTOR"));
        assertOk("PUT", project + "/members/" + user, map("projectRole", "MAINTAINER"));
        assertOk("DELETE", project + "/members/" + user, null);

        long role = create("POST", "/api/v1/project-roles", map("code", "IT_PR2", "name", "集成项目角色2"));
        assertOk("POST", "/api/v1/project-roles/" + role + "/permissions",
                map("permissionCodes", List.of("board:view")));
        assertOk("PUT", "/api/v1/project-roles/" + role, map("name", "集成项目角色2-改"));
        assertOk("DELETE", "/api/v1/project-roles/" + role, null);

        assertOk("DELETE", "/api/v1/users/" + user, null);
    }

    @Test
    void defectPlanDiagFlows() throws Exception {
        long iteration = create("POST", "/api/v1/projects/pay/iterations", map("name", "集成本批迭代"));

        // 缺陷：关联迭代 + 关联对象
        long defect = create("POST", F + "/defects",
                map("title", "集成本批缺陷", "severity", "P2", "priority", "MEDIUM"));
        assertOk("POST", F + "/defects/iteration", map("defectIds", List.of(defect), "iterationId", iteration));
        assertOk("GET", F + "/iterations", null);
        assertOk("POST", F + "/defects/" + defect + "/links", map("refType", "CASE", "refId", 1));
        assertOk("GET", F + "/defects/" + defect, null);
        assertOk("DELETE", F + "/defects/" + defect, null);

        // 计划：关联迭代 + 排期
        long plan = create("POST", F + "/plans", map("name", "集成本批计划", "environment", "test"));
        assertOk("POST", F + "/plans/iteration", map("planIds", List.of(plan), "iterationId", iteration));
        assertOk("PUT", F + "/plans/" + plan + "/schedule",
                map("startDate", "2026-10-01", "endDate", "2026-10-30"));
        assertOk("DELETE", F + "/plans/" + plan, null);
        assertOk("DELETE", "/api/v1/projects/pay/iterations/" + iteration, null);

        // 问题分析：线索 + 分析
        long diagCase = create("POST", F + "/diag-cases", map("title", "集成本批问题"));
        assertOk("GET", F + "/diag-cases/" + diagCase, null);
        assertOk("PUT", F + "/diag-cases/" + diagCase, map("title", "集成本批问题-改"));
        assertOk("POST", F + "/diag-cases/" + diagCase + "/clues", map("content", "timeout at line 3"));
        assertOk("GET", F + "/diag-cases/" + diagCase + "/clues", null);
        assertOk("GET", F + "/diag-cases/" + diagCase + "/analysis", null);
        assertOk("DELETE", F + "/diag-cases/" + diagCase, null);
    }

    @Test
    void boardSharePublicFlow() throws Exception {
        // 看板公开分享：建卡片 → 生成分享 token → 匿名只读 → 撤销 → 再读 1004
        long lane = create("POST", F + "/lanes", map("name", "分享阶段"));
        create("POST", F + "/todos", map("laneId", lane, "title", "分享卡片"));
        HttpResponse<String> created = send("POST", F + "/board/share", map());
        assertEquals(0, json(created).get("code"));
        String shareToken = (String) data(created).get("token");  // 十六进制随机串
        assertTrue(shareToken != null && !shareToken.isEmpty(), "应返回分享 token");

        // 匿名只读（公开路由，无需令牌）
        Map<String, Object> pub = data(send("GET", "/api/v1/public/board/" + shareToken, null));
        assertTrue(((List<?>) pub.get("lanes")).size() >= 1, "公开看板应含阶段");
        // 不存在的 token → 1004
        assertEquals(1004, json(send("GET", "/api/v1/public/board/not-a-token", null)).get("code"));

        // 撤销分享 → 再读 1004
        assertOk("DELETE", F + "/board/share", map());
        assertEquals(1004, json(send("GET", "/api/v1/public/board/" + shareToken, null)).get("code"));

        assertOk("DELETE", F + "/lanes/" + lane, null);
    }

    @Test
    void tenancySystemProjectFlows() throws Exception {
        // 多租户：系统 建 → 详情 → 改 → 删；项目 详情 → 改 → 临时项目建删
        assertOk("POST", "/api/v1/systems", map("name", "集成系统", "code", "it-sys2"));
        assertOk("GET", "/api/v1/systems/it-sys2", null);
        assertOk("PUT", "/api/v1/systems/it-sys2", map("name", "集成系统-改"));
        assertEquals(1004, json(send("GET", "/api/v1/systems/no-such-sys", null)).get("code"));

        assertOk("GET", "/api/v1/projects/pay", null);
        assertOk("PUT", "/api/v1/projects/pay", map("name", "支付服务", "visibility", "PUBLIC"));
        assertOk("POST", "/api/v1/projects",
                map("name", "临时项目", "slug", "tmp-proj", "systemCode", "it-sys2", "visibility", "PUBLIC"));
        assertOk("PUT", "/api/v1/projects/tmp-proj", map("name", "临时项目-改", "visibility", "PRIVATE"));
        assertOk("DELETE", "/api/v1/projects/tmp-proj", null);
        assertOk("DELETE", "/api/v1/systems/it-sys2", null);
    }

    @Test
    void boardStreamSse() throws Exception {
        // 看板实时流（SSE 长连接）：建连先收 ready，再看板变更时收到广播事件
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + F + "/board/stream"))
                .header("Authorization", "Bearer " + token)
                .header("Accept", "text/event-stream")
                .GET().build();
        HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        assertEquals(200, response.statusCode());
        assertTrue(response.headers().firstValue("Content-Type").orElse("").contains("text/event-stream"));
        InputStream stream = response.body();
        try {
            assertTrue(readUntil(stream, "event: ready", 5).contains("ready"), "建连应回 ready 帧");
            // 变更看板 → 宿主按作用域向该连接广播 board.todo.changed
            long lane = create("POST", F + "/lanes", map("name", "SSE 阶段"));
            create("POST", F + "/todos", map("laneId", lane, "title", "SSE 卡片"));
            assertTrue(readUntil(stream, "board.todo.changed", 5).contains("board.todo.changed"),
                    "看板变更应广播到流");
            assertOk("DELETE", F + "/lanes/" + lane, null);
        } finally {
            stream.close();   // 断开 → 服务端清理该连接
        }
    }

    @Test
    void boardWebhookDelivery() throws Exception {
        // 看板 Webhook：卡片变更事件 → TodoWebhookHandler 查到订阅 → WebhookSender 真投递 → 落记录
        HttpServer stub = HttpServer.create(new InetSocketAddress(0), 0);
        stub.createContext("/", exchange -> {
            byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        stub.start();
        try {
            String url = "http://127.0.0.1:" + stub.getAddress().getPort() + "/hook";
            long hook = create("POST", F + "/webhooks",
                    map("url", url, "enabled", true, "secret", "S1", "events", ""));
            long lane = create("POST", F + "/lanes", map("name", "钩子阶段"));
            long todo = create("POST", F + "/todos", map("laneId", lane, "title", "钩子卡片"));
            assertOk("PATCH", F + "/todos/" + todo + "/move", map("laneId", lane, "rank", 1024));

            List<?> records = (List<?>) json(send("GET", F + "/webhook-records", null)).get("data");
            assertTrue(records.size() >= 1, "卡片变更应触发 Webhook 投递并落记录");

            assertOk("DELETE", F + "/webhooks/" + hook, null);
            assertOk("DELETE", F + "/todos/" + todo, null);
            assertOk("DELETE", F + "/lanes/" + lane, null);
        } finally {
            stub.stop(0);
        }
    }
}
