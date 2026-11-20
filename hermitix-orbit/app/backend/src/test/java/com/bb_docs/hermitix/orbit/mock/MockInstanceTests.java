package com.bb_docs.hermitix.orbit.mock;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 挡板**实例台账 / 规则 CRUD / 命名唯一性**测试（S-98b 遗留②拆分后保留——
 * 脚本版与合规闸门测试已拆到 {@link MockScriptComplianceTests}）。夹具来自 {@link MockDbFixture}。
 */
class MockInstanceTests extends MockDbFixture {

    // ---------- 实例台账 ----------

    @Test
    void instanceCrudRoundTrip() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "征信挡板");
        body.put("systemCode", "pay");
        body.put("httpPort", 11000);
        body.put("nodeId", 7);
        Map<String, Object> created = data(new MockInstanceHandler().handle(context("POST", null, body)));
        long id = ((Number) created.get("id")).longValue();
        assertTrue(id > 0);

        List<Map<String, Object>> rows = rows(new MockInstanceHandler().handle(context("GET", null, null)));
        assertEquals(1, rows.size());
        assertEquals("征信挡板", rows.get(0).get("name"));
        assertEquals("pay", rows.get(0).get("systemCode"));
        assertEquals(11000, ((Number) rows.get(0).get("httpPort")).intValue());
        assertEquals(7, ((Number) rows.get(0).get("nodeId")).intValue());
        assertEquals("CONTAINER", rows.get(0).get("deployForm"), "部署形态默认 CONTAINER");

        // 详情路由（GET /{id}）：路径里带 id 时走单行
        Map<String, String> detailPath = new LinkedHashMap<>();
        detailPath.put("id", String.valueOf(id));
        Map<String, Object> detail = data(new MockInstanceHandler().handle(
                context("GET", detailPath, null)));
        assertEquals("征信挡板", detail.get("name"));

        Map<String, Object> update = new LinkedHashMap<>();
        update.put("name", "征信挡板-改");
        update.put("httpPort", 11001);
        update.put("nodeId", 7);
        update.put("deployForm", "VM");
        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("id", String.valueOf(id));
        assertEquals(0, code(new MockInstanceHandler().handle(context("PUT", pathVars, update))));
        rows = rows(new MockInstanceHandler().handle(context("GET", null, null)));
        assertEquals("征信挡板-改", rows.get(0).get("name"));
        assertEquals("VM", rows.get(0).get("deployForm"), "部署形态可改为 VM");

        assertEquals(0, code(new MockInstanceHandler().handle(context("DELETE", pathVars, null))));
        rows = rows(new MockInstanceHandler().handle(context("GET", null, null)));
        assertTrue(rows.isEmpty());
    }

    @Test
    void instanceRejectsBlankNameAndBadPort() {
        assertEquals(1001, code(new MockInstanceHandler().handle(
                context("POST", null, Map.of("name", "")))));
        assertEquals(1001, code(new MockInstanceHandler().handle(
                context("POST", null, Map.of("name", "x", "httpPort", 99999)))));
    }

    /** 禁平台本机（S-94）：平台管理的实例必须指定部署机器；外部登记豁免；部署形态须合法。 */
    @Test
    void managedInstanceRequiresTargetNode() {
        // managed（external=0）没给 nodeId → 1001（挡板不支持部署到平台本机）
        assertEquals(1001, code(new MockInstanceHandler().handle(
                context("POST", null, Map.of("name", "无机器")))));
        // 非法部署形态 → 1001
        assertEquals(1001, code(new MockInstanceHandler().handle(context("POST", null,
                new LinkedHashMap<>(Map.of("name", "形态错", "nodeId", 7, "deployForm", "POD"))))));
        // external=1 豁免（只登记地址，平台不部署）
        assertEquals(0, code(new MockInstanceHandler().handle(
                context("POST", null, new LinkedHashMap<>(Map.of("name", "外部挡板", "external", 1))))));
        // 给了机器 + 合法形态 → 通过
        assertEquals(0, code(new MockInstanceHandler().handle(context("POST", null,
                new LinkedHashMap<>(Map.of("name", "虚机挡板", "nodeId", 3, "deployForm", "VM"))))));
    }

    /** 池治理部署目标（S-97）：挂了环境池，机器必须是该池成员。 */
    @Test
    void instanceTargetMustBePoolMember() {
        // P5/S-215 池合并：环境池 = ops_pool（MOCK 域），成员在 ops_pool_node
        long pool = db.insert("insert into ops_pool (name, `form`, domains, node_kind, scope) "
                + "values (?, 'VM', 'MOCK', 'OPS', 'PLATFORM')", java.util.Arrays.asList("池A"));
        db.insert("insert into ops_pool_node (pool_id, node_id) values (?, ?)",
                java.util.Arrays.asList(pool, 7));
        // 挂池 + 机器是成员 → 通过
        assertEquals(0, code(new MockInstanceHandler().handle(context("POST", null,
                new LinkedHashMap<>(Map.of("name", "池内实例", "nodeId", 7, "poolId", pool))))));
        // 挂池 + 机器非成员 → 1001
        assertEquals(1001, code(new MockInstanceHandler().handle(context("POST", null,
                new LinkedHashMap<>(Map.of("name", "池外实例", "nodeId", 9, "poolId", pool))))));
        // 不挂池 → 不受池约束
        assertEquals(0, code(new MockInstanceHandler().handle(context("POST", null,
                new LinkedHashMap<>(Map.of("name", "散例", "nodeId", 9))))));
    }

    // ---------- 交易规则 ----------

    @Test
    void ruleCrudScopedToInstance() {
        long a = instance("实例A");
        long b = instance("实例B");
        rule(a, "查询", "GET", "/api/q", 200, "{\"code\":0}");

        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("instanceId", String.valueOf(b));
        List<Map<String, Object>> rows = ruleRows(new MockRuleHandler().handle(context("GET", pathVars, null)));
        assertTrue(rows.isEmpty(), "B 实例不应看到 A 的规则");

        pathVars.put("instanceId", String.valueOf(a));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "下单");
        body.put("method", "POST");
        body.put("path", "/api/order");
        body.put("respStatus", 500);
        body.put("respBody", "{\"code\":9}");
        Map<String, Object> created = data(new MockRuleHandler().handle(context("POST", pathVars, body)));
        long ruleId = ((Number) created.get("id")).longValue();

        rows = ruleRows(new MockRuleHandler().handle(context("GET", pathVars, null)));
        assertEquals(2, rows.size());

        Map<String, Object> update = new LinkedHashMap<>();
        update.put("method", "PUT");
        update.put("path", "/api/order2");
        Map<String, String> rulePath = new LinkedHashMap<>();
        rulePath.put("instanceId", String.valueOf(a));
        rulePath.put("id", String.valueOf(ruleId));
        assertEquals(0, code(new MockRuleHandler().handle(context("PUT", rulePath, update))));

        assertEquals(0, code(new MockRuleHandler().handle(context("DELETE", rulePath, null))));
        rows = ruleRows(new MockRuleHandler().handle(context("GET", pathVars, null)));
        assertEquals(1, rows.size());

        rulePath.put("instanceId", "99999");
        assertEquals(1004, code(new MockRuleHandler().handle(context("GET", rulePath, null))),
                "实例不存在应 1004");
    }

    @Test
    void ruleRejectsBadMethodAndStatus() {
        long a = instance("校验实例");
        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("instanceId", String.valueOf(a));
        assertEquals(1001, code(new MockRuleHandler().handle(context("POST", pathVars,
                Map.of("path", "/x", "method", "TRACE")))));
        assertEquals(1001, code(new MockRuleHandler().handle(context("POST", pathVars,
                Map.of("path", "/x", "method", "GET", "respStatus", 99)))));
        assertEquals(1001, code(new MockRuleHandler().handle(context("POST", pathVars,
                Map.of("method", "GET")))));
    }

    // ---------- 脚本模式（S-93a） ----------

    @Test
    void duplicateNameInSameProjectRejected() {
        // 第一次没有冲突 → 建得出来
        assertEquals(0, code(new MockInstanceHandler().handle(
                context("POST", null, instanceBody("挡板A", 5)))));
        // 同项目同名 → 拒
        assertEquals(1005, code(new MockInstanceHandler().handle(
                context("POST", null, instanceBody("挡板A", 5)))),
                "同项目同名应被拒");
    }

    /** 同名不同项目**允许**——唯一键是「项目 × 名字」，不是全局唯一。 */
    @Test
    void sameNameAcrossProjectsAllowed() {
        assertEquals(0, code(new MockInstanceHandler().handle(
                context("POST", null, instanceBody("同名挡板", 5)))));
        assertEquals(0, code(new MockInstanceHandler().handle(
                context("POST", null, instanceBody("同名挡板", 6)))),
                "不同项目该能建同名");
    }

    /** 平台级实例（projectId 空）也要查重——MySQL 的 NULL 不参与唯一判断，DB 层拦不住。 */
    @Test
    void platformLevelDuplicateNameRejected() {
        assertEquals(0, code(new MockInstanceHandler().handle(
                context("POST", null, instanceBody("平台级挡板", null)))));
        assertEquals(1005, code(new MockInstanceHandler().handle(
                context("POST", null, instanceBody("平台级挡板", null)))),
                "平台级同名也应由服务端拦住（唯一索引对 NULL 不生效）");
    }

    /** 编辑时只改名不改别的，不能撞自己的行（excludeId）。 */
    @Test
    void renameOwnInstancePasses() {
        long id = ((Number) data(new MockInstanceHandler().handle(
                context("POST", null, instanceBody("待改名", 5)))).get("id")).longValue();
        Map<String, Object> body = instanceBody("改过名", 5);
        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("id", String.valueOf(id));
        assertEquals(0, code(new MockInstanceHandler().handle(context("PUT", pathVars, body))),
                "改成新名字应放行（排除自己）");
        assertEquals(1005, code(new MockInstanceHandler().handle(
                context("POST", null, instanceBody("改过名", 5)))),
                "改名后原名应释放、新名应占住");
    }

    /** 软删要释放键：删掉「挡板A」后，同名能再建（否则永久撞 1007 / 1005）。 */
    @Test
    void softDeleteReleasesTheName() {
        long id = ((Number) data(new MockInstanceHandler().handle(
                context("POST", null, instanceBody("可删挡板", 5)))).get("id")).longValue();
        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("id", String.valueOf(id));
        assertEquals(0, code(new MockInstanceHandler().handle(context("DELETE", pathVars, null))));
        assertEquals(0, code(new MockInstanceHandler().handle(
                context("POST", null, instanceBody("可删挡板", 5)))),
                "软删后同名应能再建（name 被改写成 name#deleted#-id 释放了键）");
    }

}