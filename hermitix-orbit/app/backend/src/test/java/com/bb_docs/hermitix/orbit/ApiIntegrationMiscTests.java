package com.bb_docs.hermitix.orbit;

import com.bb_docs.hermitix.orbit.auth.sso.LdapTestServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 零散的 CRUD / 边界流：日历分类、报告模板、执行机注册。都是接口可直达的小流程。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
class ApiIntegrationMiscTests extends ApiIntegrationBase {

    @BeforeAll
    static void startServer() throws Exception {
        boot();
    }

    @AfterAll
    static void stopServer() throws Exception {
        shutdown();
    }

    @Test
    void scheduleCategoryCrud() throws Exception {
        long category = create("POST", F + "/schedule-categories",
                map("name", "集成分类X", "color", "#ffffff", "orderIndex", 1));
        assertOk("PUT", F + "/schedule-categories/" + category, map("name", "集成分类X-改", "color", "#000000"));
        assertEquals(1001, json(send("PUT", F + "/schedule-categories/" + category, map())).get("code")); // 缺名称
        assertEquals(1004, json(send("DELETE", F + "/schedule-categories/999999", null)).get("code"));
        assertOk("DELETE", F + "/schedule-categories/" + category, null);
    }

    @Test
    void reportTemplateCrud() throws Exception {
        assertOk("GET", F + "/report-templates", null);
        long template = create("POST", F + "/report-templates",
                map("name", "集成模板", "scope", "PERF", "body", "# 标题", "format", "MARKDOWN"));
        assertOk("GET", F + "/report-templates?scope=PERF", null);
        assertOk("POST", F + "/report-templates", map("id", template, "name", "集成模板-改", "body", "# 改"));
        assertEquals(1001, json(send("POST", F + "/report-templates", map("body", "x"))).get("code")); // 缺名称
        assertOk("DELETE", F + "/report-templates?id=" + template, null);
        assertEquals(1001, json(send("DELETE", F + "/report-templates", null)).get("code"));            // 缺 id
    }

    @Test
    void nodeRegisterFlow() throws Exception {
        long node = create("POST", "/api/v1/nodes", map("name", "集成注册节点", "concurrency", 1));
        // 预建的离线节点：注册 → ONLINE（执行机与平台的唯一握手）
        assertOk("POST", "/api/v1/nodes/register",
                map("name", "集成注册节点", "address", "10.0.0.5", "concurrency", 2));
        assertEquals(1001, json(send("POST", "/api/v1/nodes/register", map())).get("code"));           // 缺 name
        assertEquals(1004, json(send("POST", "/api/v1/nodes/register",
                map("name", "不存在的节点"))).get("code"));                                                // 未预建
        // 维护中的节点：拒绝注册（1005）
        assertOk("POST", "/api/v1/nodes/" + node + "/maintenance", map());
        assertEquals(1005, json(send("POST", "/api/v1/nodes/register",
                map("name", "集成注册节点"))).get("code"));
    }

    @Test
    void milestonesAndPlanUpdate() throws Exception {
        // 里程碑（计划页）：建 / 列 / 改 / 校验 / 删
        long milestone = create("POST", F + "/milestones", map("name", "里程碑1", "status", "PLANNED",
                "dueDate", "2026-11-01", "owner", "张三"));
        assertOk("GET", F + "/milestones", null);
        assertOk("PUT", F + "/milestones/" + milestone, map("name", "里程碑1-改", "status", "REACHED"));
        assertEquals(1001, json(send("POST", F + "/milestones", map("dueDate", "x"))).get("code")); // 缺名称
        assertOk("DELETE", F + "/milestones/" + milestone, null);

        // 计划更新（PUT）：需带一个场景步骤
        long scenario = create("POST", F + "/scenarios", map("name", "计划更新场景"));
        long plan = create("POST", F + "/perf-plans", map("name", "计划A", "triggerType", "MANUAL",
                "scenes", List.of(map("scenarioId", scenario))));
        assertOk("PUT", F + "/perf-plans/" + plan, map("name", "计划A-改", "description", "d",
                "scenes", List.of(map("scenarioId", scenario))));
        assertEquals(1001, json(send("PUT", F + "/perf-plans/" + plan, map("name", " "))).get("code"));
        assertEquals(1004, json(send("PUT", F + "/perf-plans/999999", map("name", "x"))).get("code"));
        assertOk("DELETE", F + "/perf-plans/" + plan, null);
        assertOk("DELETE", F + "/scenarios/" + scenario, null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void scriptElementSaveAndVersionRestore() throws Exception {
        long scenario = create("POST", F + "/scenarios", map("name", "元素保存场景"));
        String jmx = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<jmeterTestPlan version=\"1.2\"><hashTree><TestPlan testname=\"t\"/><hashTree>"
                + "<ThreadGroup testname=\"组1\"><stringProp name=\"ThreadGroup.num_threads\">1</stringProp>"
                + "</ThreadGroup><hashTree/></hashTree></hashTree></jmeterTestPlan>";
        assertOk("PUT", F + "/scenarios/" + scenario + "/script", map("content", jmx, "filename", "s.jmx"));

        // 元件属性就地保存（编辑器右栏）：地址 + 属性
        assertOk("POST", F + "/scenarios/" + scenario + "/script/element",
                map("path", "0/0", "attrs", map("testname", "组1-改")));
        // 版本列表 → 恢复到第 1 版
        List<Map<String, Object>> versions = (List<Map<String, Object>>) json(
                send("GET", F + "/scenarios/" + scenario + "/script/versions", null)).get("data");
        if (versions != null && !versions.isEmpty()) {
            long vid = ((Number) versions.get(0).get("id")).longValue();
            assertOk("POST", F + "/scenarios/" + scenario + "/script/versions/" + vid + "/restore", map());
        }
        assertEquals(1004, json(send("POST", F + "/scenarios/" + scenario + "/script/versions/999999/restore",
                map())).get("code"));
        assertOk("DELETE", F + "/scenarios/" + scenario, null);
    }

    @Test
    void personalNoteCanvasCrud() throws Exception {
        long canvas = create("POST", "/api/v1/me/note-canvases", map("name", "个人画布"));
        assertOk("PUT", "/api/v1/me/note-canvases/" + canvas, map("name", "个人画布-改"));
        assertOk("DELETE", "/api/v1/me/note-canvases/" + canvas, null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void scenarioStartWithExplicitGroups() throws Exception {
        long scenario = create("POST", F + "/scenarios", map("name", "带组启动场景"));
        // 显式带 groups（覆盖"请求体给组"分支 + 执行组落库循环：mode/onError 空值回落、name 兜底）
        HttpResponse<String> started = send("POST", F + "/scenarios/" + scenario + "/start", map(
                "parallel", "false",          // truthy(String) 分支
                "onError", "stop_thread",
                "note", "备注",
                "groups", List.of(
                        map("groupName", "组A", "users", 3, "rampUpSec", 1, "durationSec", 10, "mode", "duration",
                                "loops", 1, "delaySec", 0, "onError", "continue"),
                        map("name", "组B", "users", 2, "mode", "", "onError", ""))));
        assertEquals(0, json(started).get("code"));
        Map<String, Object> data = data(started);
        assertEquals(2, data.get("groups"));
        assertEquals(5, data.get("users"));
        assertEquals(Boolean.FALSE, data.get("parallel"));
        assertEquals("STOP_THREAD", data.get("onError"));

        // 数字型 parallel（truthy(Number) 分支）
        HttpResponse<String> again = send("POST", F + "/scenarios/" + scenario + "/start",
                map("parallel", 1, "groups", List.of(map("groupName", "G", "users", 1))));
        assertEquals(Boolean.TRUE, data(again).get("parallel"));

        assertOk("DELETE", F + "/scenarios/" + scenario, null);
    }

    @Test
    void projectUpdateDeleteAndVisibilityBranches() throws Exception {
        // 改可见性非法 → 1001；同 slug（不改）→ 直接更新
        assertEquals(1001, json(send("PUT", "/api/v1/projects/pay",
                map("name", "支付服务", "visibility", "NOPE"))).get("code"));
        assertOk("PUT", "/api/v1/projects/pay", map("name", "支付服务", "slug", "pay"));
        // 临时项目：建 → 改 slug + 可见性 → 删
        assertOk("POST", "/api/v1/projects",
                map("name", "临时2", "slug", "tmp2", "systemCode", "it-sys", "visibility", "PUBLIC"));
        assertOk("PUT", "/api/v1/projects/tmp2",
                map("name", "临时2改", "slug", "tmp2b", "visibility", "PRIVATE"));
        assertOk("DELETE", "/api/v1/projects/tmp2b", null);

        // 非管理员视角：项目列表走 visibleWhere 非 admin 分支；管理系统 → 403
        create("POST", "/api/v1/users", map("username", "viewer2", "password", "Vw@123456",
                "nickname", "旁观者", "roles", List.of()));
        String viewerToken = (String) data(send("POST", "/api/v1/auth/login",
                map("username", "viewer2", "password", "Vw@123456"))).get("accessToken");
        assertEquals(200, sendWithAuth("GET", "/api/v1/projects", "Bearer " + viewerToken).statusCode());
        assertEquals(1003, json(sendWithAuth("DELETE", "/api/v1/systems/it-sys",
                "Bearer " + viewerToken)).get("code"));
    }

    @Test
    void projectRoleBranches() throws Exception {
        String roles = "/api/v1/project-roles";
        // 建：编码非法 1001 / 缺名 1001 / 重名 1005
        assertEquals(1001, json(send("POST", roles, map("code", "bad-code", "name", "x"))).get("code"));
        assertEquals(1001, json(send("POST", roles, map("code", "OK_CODE1"))).get("code"));
        long role = create("POST", roles, map("code", "OK_CODE2", "name", "集成角色2"));
        assertEquals(1005, json(send("POST", roles, map("code", "OK_CODE2", "name", "x"))).get("code"));
        // 改：缺名 1001 / 不存在 1004
        assertEquals(1001, json(send("PUT", roles + "/" + role, map())).get("code"));
        assertEquals(1004, json(send("PUT", roles + "/999999", map("name", "x"))).get("code"));
        // 删：不存在 1004 / 内置不可删 1006
        assertEquals(1004, json(send("DELETE", roles + "/999999", null)).get("code"));
        long builtin = findId("GET", roles, "code", "MAINTAINER");
        if (builtin > 0) {
            assertEquals(1006, json(send("DELETE", roles + "/" + builtin, null)).get("code"));
        }
        // 有成员在使用 → 1005；改派后即可删
        long user = create("POST", "/api/v1/users", map("username", "prmember", "password", "Pm@123456",
                "nickname", "项目成员", "roles", List.of()));
        assertOk("POST", "/api/v1/projects/pay/members", map("userId", user, "projectRole", "OK_CODE2"));
        assertEquals(1005, json(send("DELETE", roles + "/" + role, null)).get("code"));
        assertOk("DELETE", "/api/v1/projects/pay/members/" + user, null);
        assertOk("DELETE", roles + "/" + role, null);
        // 我在本项目的有效权限
        assertOk("GET", "/api/v1/projects/pay/my-permissions", null);
    }

    @Test
    void poolSchedulerStrategies() throws Exception {
        long nodeA = create("POST", "/api/v1/nodes", map("name", "策略节点A", "concurrency", 3));
        long nodeB = create("POST", "/api/v1/nodes", map("name", "策略节点B", "concurrency", 3));
        assertOk("POST", "/api/v1/nodes/" + nodeA + "/online", map());
        assertOk("POST", "/api/v1/nodes/" + nodeB + "/online", map());

        // ROUND_ROBIN：两个待执行 → 两节点轮流各领一个（游标推进）
        // S-245：池合并（S-215/P5b）后池走 ops 单源——domains=[PERF]、nodeIds 扁平、
        // 控制机经 controllerNodeId 指定；mode/strategy 落 ops_pool_sched，perf 侧只读。
        long roundRobin = create("POST", "/api/v1/ops/pools", map("name", "轮询池",
                "domains", List.of("PERF"), "mode", "DIRECT", "strategy", "ROUND_ROBIN",
                "nodeIds", List.of(nodeA, nodeB)));
        long scenario1 = create("POST", F + "/scenarios", map("name", "轮询场景1"));
        assertOk("PUT", F + "/scenarios/" + scenario1 + "/run-config", map("mode", "SINGLE", "poolId", roundRobin));
        long scenario2 = create("POST", F + "/scenarios", map("name", "轮询场景2"));
        assertOk("PUT", F + "/scenarios/" + scenario2 + "/run-config", map("mode", "SINGLE", "poolId", roundRobin));
        assertOk("POST", F + "/scenarios/" + scenario1 + "/start", map("parallel", true));
        assertOk("POST", F + "/scenarios/" + scenario2 + "/start", map("parallel", true));
        assertEquals(Boolean.TRUE, data(send("POST", "/api/v1/executions/claim", map("nodeId", nodeA))).get("claimed"));
        assertEquals(Boolean.TRUE, data(send("POST", "/api/v1/executions/claim", map("nodeId", nodeB))).get("claimed"));

        // 主从池：只认控制机（工作机领不到）；控制机 = controllerNodeId 指定的那台
        long masterSlave = create("POST", "/api/v1/ops/pools", map("name", "主从池",
                "domains", List.of("PERF"), "mode", "MASTER_SLAVE", "strategy", "LEAST_BUSY",
                "controllerNodeId", nodeA, "nodeIds", List.of(nodeA, nodeB)));
        long scenario3 = create("POST", F + "/scenarios", map("name", "主从场景"));
        assertOk("PUT", F + "/scenarios/" + scenario3 + "/run-config", map("mode", "SINGLE", "poolId", masterSlave));
        assertOk("POST", F + "/scenarios/" + scenario3 + "/start", map("parallel", true));
        assertEquals(Boolean.FALSE, data(send("POST", "/api/v1/executions/claim", map("nodeId", nodeB))).get("claimed"));
        assertEquals(Boolean.TRUE, data(send("POST", "/api/v1/executions/claim", map("nodeId", nodeA))).get("claimed"));

        // 清理：先解引用（run-config 置空——删场景是软删、不解 pool_ref，「在用」反查仍命中），
        // 再删池（池删除有「在用」保护，S-234 P6 池侧）
        for (long sid : List.of(scenario1, scenario2, scenario3)) {
            assertOk("PUT", F + "/scenarios/" + sid + "/run-config", map("poolId", null));
        }
        assertOk("DELETE", F + "/scenarios/" + scenario1, null);
        assertOk("DELETE", F + "/scenarios/" + scenario2, null);
        assertOk("DELETE", F + "/scenarios/" + scenario3, null);
        assertOk("DELETE", "/api/v1/ops/pools/" + roundRobin, null);
        assertOk("DELETE", "/api/v1/ops/pools/" + masterSlave, null);
    }

    @Test
    void ssoLdapLoginSuccess() throws Exception {
        // 假 LDAP：bind 成功 + 搜出邮箱 → LDAP 登录发令牌（覆盖 SsoRoutes 的 LDAP 成功路径）
        try (LdapTestServer ldap = new LdapTestServer("ldap1@corp.com")) {
            long provider = create("POST", "/api/v1/login-providers", map("type", "LDAP", "name", "集成LDAP成功",
                    "enabled", true, "ldapUrl", ldap.url(), "ldapBaseDn", "dc=example",
                    "ldapUserDnPattern", "uid={0},dc=example", "ldapAttrUsername", "uid",
                    "ldapAttrEmail", "mail", "autoCreate", true));
            Map<String, Object> login = data(send("POST", "/api/v1/auth/sso/" + provider + "/ldap",
                    map("username", "ldap1", "password", "pw")));
            assertTrue(login.get("accessToken") != null, "LDAP 登录应发令牌：" + login);
            assertOk("DELETE", "/api/v1/login-providers/" + provider, null);
        }
    }

    @Test
    void knowledgeListFilters() throws Exception {
        create("POST", F + "/knowledge", map("title", "kb-alpha", "content", "内容", "kind", "FAQ", "tags", "a,b"));
        create("POST", F + "/knowledge", map("title", "kb-beta", "content", "内容2"));
        assertEquals(1001, json(send("POST", F + "/knowledge", map("content", "x"))).get("code")); // 缺标题
        // 列表过滤：类型 / 标签 / 关键词 / 排序（hot）；用 ASCII 关键词避免 URI 编码问题
        assertOk("GET", F + "/knowledge?kind=FAQ", null);
        assertOk("GET", F + "/knowledge?tag=a", null);
        assertOk("GET", F + "/knowledge?keyword=alpha", null);
        assertOk("GET", F + "/knowledge?sort=hot", null);
    }
}
