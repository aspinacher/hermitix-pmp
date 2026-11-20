package com.bb_docs.hermitix.orbit.mock;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 挡板**脚本版 / 合规闸门 / conf 透传**测试（S-98b 遗留②：自 MockInstanceTests 拆出，
 * 与实例 CRUD 测试分文件，各守 500 行规范）。夹具来自 {@link MockDbFixture}。
 */
class MockScriptComplianceTests extends MockDbFixture {

    private static final String USER_SCRIPT = "void execute(request, response) {\n"
            + "    def acct = request.param('acct')\n"
            + "    response.status(200).body(\"{\\\"acct\\\":\\\"${acct}\\\"}\")\n"
            + "}\n";

    @Test
    void scriptRuleSavesValidatesAndPacksVerbatim() throws Exception {
        long inst = instance("脚本实例");
        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("instanceId", String.valueOf(inst));

        // 校验：脚本版没给 scriptBody → 1001；给了但缺 execute 定义 → 1001
        assertEquals(1001, code(new MockRuleHandler().handle(context("POST", pathVars,
                Map.of("path", "/s", "scriptMode", 1)))));
        assertEquals(1001, code(new MockRuleHandler().handle(context("POST", pathVars,
                Map.of("path", "/s", "scriptMode", 1, "scriptBody", "println 'no entry'")))));

        // 合法脚本：保存 → 读回 scriptMode/scriptBody
        Map<String, Object> created = data(new MockRuleHandler().handle(context("POST", pathVars, new LinkedHashMap<>(Map.of(
                "path", "/api/pay/query", "method", "GET", "scriptMode", 1, "scriptBody", USER_SCRIPT)))));
        long rid = ((Number) created.get("id")).longValue();
        List<Map<String, Object>> saved = ruleRows(new MockRuleHandler().handle(context("GET", pathVars, null)));
        Map<String, Object> row = saved.get(0);
        assertEquals(1, ((Number) row.get("scriptMode")).intValue());
        assertEquals(USER_SCRIPT, String.valueOf(row.get("scriptBody")).replace("\r\n", "\n"));

        // 打包分叉：main.groovy 是用户脚本文本原样（不是三板斧模板）
        Map<String, String> pack = new LinkedHashMap<>();
        pack.put("id", String.valueOf(inst));
        Map<String, Object> result = data(new MockTxnPackage().handle(context("GET", pack, null)));
        Map<String, String> entries = unzip((String) result.get("content"));
        String packed = entries.get("txn1/main.groovy");
        // 目录名取规则 name——没给 name 时兜底 txn{index}；断言只看脚本体在不在
        String packedScript = entries.values().stream()
                .filter(v -> v.contains("def acct")).findFirst().orElse("");
        assertTrue(packedScript.replace("\r\n", "\n").contains(
                USER_SCRIPT.replace("\r\n", "\n").trim()),
                "脚本版 main.groovy 应是用户脚本文本原样，实际：" + packed);
        assertTrue(!entries.isEmpty() && entries.keySet().stream().anyMatch(k -> k.endsWith("/transaction.yaml")
                && entries.get(k).contains("method: GET")),
                "transaction.yaml 仍从规则列取声明");
    }

    // ---------- 合规闸门（S-221，并入 S-183） ----------

    /**
     * 保存与打包两处都要拦住不合规的脚本。
     *
     * <p><b>为什么打包也要拦</b>：规则可能在保存之后才变得不合规（规则集被改、
     * 或脚本是绕过保存口直接写库的）。而<b>打包是最后一道闸</b>——
     * 下发的内容正是从这里出去的。</p>
     */
    @Test
    void complianceGateRejectsBadScriptOnSaveAndOnPack() {
        long inst = instance("闸门实例");
        Map<String, String> ruleVars = new LinkedHashMap<>();
        ruleVars.put("instanceId", String.valueOf(inst));

        // **死循环**（有 execute 定义，但循环无出口）——此前**完全拦不住**
        String looping = "void execute(request, response) {\n"
                + "  while(true) {\n"
                + "    response.status(200).body('x')\n"
                + "  }\n"
                + "}\n";
        assertEquals(1001, code(new MockRuleHandler().handle(context("POST", ruleVars, new LinkedHashMap<>(Map.of(
                "path", "/loop", "method", "GET", "scriptMode", 1, "scriptBody", looping))))),
                "死循环脚本应被保存闸门拦下");

        // **危险调用**
        String dangerous = "void execute(request, response) {\n"
                + "  System.exit(0)\n"
                + "}\n";
        assertEquals(1001, code(new MockRuleHandler().handle(context("POST", ruleVars, new LinkedHashMap<>(Map.of(
                "path", "/danger", "method", "GET", "scriptMode", 1, "scriptBody", dangerous))))),
                "危险调用应被保存闸门拦下");

        // **绕过保存口**（直接写库）→ 打包闸门仍要拦住
        db.execute("insert into mock_rule (instance_id, name, method, path, resp_status, resp_body,"
                + " delay_ms, enabled, order_index, script_mode, script_body, create_time, update_time, is_deleted)"
                + " values (?, '偷渡', 'GET', '/sneak', 200, '', 0, 1, 0, 1, ?, ?, ?, 0)",
                List.of(inst, looping, "2026-01-01 00:00:00", "2026-01-01 00:00:00"));
        Map<String, String> packVars = new LinkedHashMap<>();
        packVars.put("id", String.valueOf(inst));
        assertEquals(1001, code(new MockTxnPackage().handle(context("GET", packVars, null))),
                "绕过保存写入的坏脚本，打包时也要拦");
    }

    /** 合规脚本不该被闸门误伤（能存也能打包）。 */
    @Test
    void complianceGateAcceptsGoodScript() {
        long inst = instance("好脚本实例");
        Map<String, String> ruleVars = new LinkedHashMap<>();
        ruleVars.put("instanceId", String.valueOf(inst));
        assertEquals(0, code(new MockRuleHandler().handle(context("POST", ruleVars, new LinkedHashMap<>(Map.of(
                "path", "/ok", "method", "GET", "scriptMode", 1, "scriptBody", USER_SCRIPT))))),
                "合规脚本不该被拦");

        Map<String, String> packVars = new LinkedHashMap<>();
        packVars.put("id", String.valueOf(inst));
        assertEquals(0, code(new MockTxnPackage().handle(context("GET", packVars, null))),
                "合规脚本不该拦打包");
    }

    // ---------- 实例名项目内唯一（S-173）----------

    /** 建一个实例用的 body（默认挂 node 7，满足 S-94 的「必须指定部署机器」）。 */


    // ---------- 实例级 conf（S-182 P1，40 册 §3.3：OpenResty 的 nginx.conf 真源）----------

    // ---------- 实例级 conf（S-182 P1，40 册 §3.3：OpenResty 的 nginx.conf 真源）----------

    @Test
    void confBodyRoundTripsThroughDedicatedPort() {
        long id = instance("征信挡板");

        // 未编辑 ⇒ GET 回 {confBody: null}
        Map<String, Object> initial = data(new MockInstanceHandler().handle(confContext("GET", id, null)));
        assertTrue(initial.containsKey("confBody"), "conf 口应回 confBody 键");
        assertTrue(initial.get("confBody") == null, "null = 未编辑");

        // PUT 写入 → GET 读回
        String conf = "worker_processes 1;\nevents {}\nhttp { server { listen 80; } }";
        assertEquals(0, code(new MockInstanceHandler().handle(
                confContext("PUT", id, new LinkedHashMap<>(Map.of("confBody", conf))))));
        assertEquals(conf, data(new MockInstanceHandler().handle(confContext("GET", id, null))).get("confBody"));

        // **实例表单整体保存不带该列**：改名 / 改端口不应清掉 conf
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("name", "征信挡板二");
        update.put("httpPort", 11001);
        update.put("nodeId", 1);
        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("id", String.valueOf(id));
        assertEquals(0, code(new MockInstanceHandler().handle(context("PUT", pathVars, update))));
        assertEquals(conf, data(new MockInstanceHandler().handle(confContext("GET", id, null))).get("confBody"),
                "实例 insert/update 不带 conf_body——独立小口写，防表单保存误清");
    }

    /** conf 小口的上下文：**带 path**——handler 按 {@code path.endsWith("/conf")} 分流，
     *  单测直接调 handle 不经路由器，得自己把 path 补上（否则落到实例整体保存口）。 */
    private ScriptContext confContext(String method, long id, Map<String, Object> body) {
        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("id", String.valueOf(id));
        ScriptContext ctx = context(method, pathVars, body);
        ctx.request.path = "/api/v1/mock-instances/" + id + "/conf";
        return ctx;
    }



}