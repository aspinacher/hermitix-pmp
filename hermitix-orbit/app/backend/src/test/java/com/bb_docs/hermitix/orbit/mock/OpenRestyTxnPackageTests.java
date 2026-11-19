package com.bb_docs.hermitix.orbit.mock;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S-182 P1 的**打包分发与闸门语言分发**（40 册 §四/§八）：
 *
 * <ol>
 *   <li>openresty 包结构：conf/nginx.conf（conf_body 原样）+ lua/&lt;交易名&gt;.lua（script_body 原样）、
 *       空脚本与停用规则跳过、txnCount 只数实际进包的；</li>
 *   <li>重名交易 -2/-3 去重；</li>
 *   <li>conf 未保存 ⇒ 1001 拒绝打包（平台不生成 conf）；全空 ⇒ 1004；</li>
 *   <li>闸门语言分发：lua 不被 EXECUTE_MISSING 误拦（收窄为 groovy）、
 *       L1 风险规则对 lua 照拦、groovy 在 disguiser 实例上行为不变。</li>
 * </ol>
 *
 * <p>用真 SQLite + 真处理器 + 真 SQL 目录跑（与其它 mock 单测同法）。</p>
 *
 * @author aspinacher
 * @since 2026-11-18
 */
class OpenRestyTxnPackageTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("mock.instance.list")) {
            SqlCatalog.loadText("mock", Files.readString(
                    Path.of("app/plugins/mock/sql/mock.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("mock-openresty-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("openresty.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/mock/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        // 种入两种内置运行时（disguiser + openresty）——闸门语言分发按实例 runtime 查表
        new MockRuntimeHandler().handle(ctx());
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void freshScope() {
        db.execute("delete from mock_rule");
        db.execute("delete from mock_instance");
    }

    // ---------- 造数 ----------

    private static long openrestyInstance(String name, String confBody) {
        return db.insert("insert into mock_instance (name, system_code, project_id, node_id, http_port, "
                + "work_dir, deploy_artifact_id, external, status, description, create_time, "
                + "update_time, is_deleted, runtime_code, conf_body) values (?, null, null, null, 8080, null, null, 0, "
                + "'UNKNOWN', null, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0, 'openresty', ?)",
                Arrays.asList(name, confBody));
    }

    private static long disguiserInstance(String name) {
        return db.insert("insert into mock_instance (name, system_code, project_id, node_id, http_port, "
                + "work_dir, deploy_artifact_id, external, status, description, create_time, "
                + "update_time, is_deleted, runtime_code, conf_body) values (?, null, null, null, 11000, null, null, 0, "
                + "'UNKNOWN', null, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0, null, null)",
                Arrays.asList(name));
    }

    private static void luaRule(long instanceId, String name, String body, int enabled) {
        db.insert("insert into mock_rule (instance_id, name, method, path, resp_status, resp_headers, "
                + "resp_body, delay_ms, enabled, order_index, script_mode, script_body, create_time, "
                + "update_time, is_deleted) values (?, ?, 'ANY', '/', 200, null, null, 0, ?, 0, 1, ?, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)",
                Arrays.asList(instanceId, name, enabled, body));
    }

    private static ScriptContext packContext(long instanceId) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("id", String.valueOf(instanceId));
        request.pathVars = pathVars;
        ctx.request = request;
        return ctx;
    }

    private ScriptContext ruleContext(String method, long instanceId, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = method;
        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("instanceId", String.valueOf(instanceId));
        request.pathVars = pathVars;
        request.body = body == null ? new LinkedHashMap<>() : body;
        ctx.request = request;
        return ctx;
    }

    private static ScriptContext ctx() {
        ScriptContext ctx = new ScriptContext(db);
        ctx.user = Map.of("username", "tester", "roles", Arrays.asList("ADMIN"));
        ctx.request = new ServerRequest();
        ctx.request.body = new LinkedHashMap<>();
        return ctx;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    private static int code(Object envelope) {
        return (Integer) ((Map<?, ?>) envelope).get("code");
    }

    private static String message(Object envelope) {
        return String.valueOf(((Map<?, ?>) envelope).get("message"));
    }

    /** 解 zip：entry 名 → 文本内容。 */
    private static Map<String, String> unzip(String base64) throws Exception {
        Map<String, String> entries = new LinkedHashMap<>();
        byte[] bytes = Base64.getDecoder().decode(base64);
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entries.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return entries;
    }

    // ---------- ① 包结构：conf/ + lua/ ----------

    @Test
    void openrestyPackageContainsConfAndLuaDirs() throws Exception {
        String conf = "worker_processes 1;\nevents {}\nhttp { server { listen 80; } }";
        String script = "ngx.status = 200\nngx.say('ok')";
        long id = openrestyInstance("征信挡板", conf);
        luaRule(id, "下单查询", script, 1);
        luaRule(id, "回单推送", "ngx.status = 500", 1);
        luaRule(id, "停用的", "ngx.say(0)", 0);      // 停用 → forPack 不出
        luaRule(id, "空脚本", null, 1);               // 空脚本 → 跳过不进包

        Map<String, Object> result = data(new MockTxnPackage().handle(packContext(id)));
        assertEquals("征信挡板.zip", result.get("fileName"));
        assertEquals(2, result.get("txnCount"), "txnCount 只数实际进包的 lua（空脚本与停用规则不计）");

        Map<String, String> entries = unzip((String) result.get("content"));
        assertTrue(entries.keySet().equals(
                        new TreeSet<>(Set.of("conf/nginx.conf", "lua/下单查询.lua", "lua/回单推送.lua"))),
                "包结构 = conf/ + lua/（40 册 §四），实际：" + entries.keySet());
        assertEquals(conf, entries.get("conf/nginx.conf"),
                "conf_body 原样进包（IDE 文件就是打包真源，平台不生成 conf）");
        assertEquals(script, entries.get("lua/下单查询.lua"), "script_body 原样进包");
    }

    // ---------- ② 重名 -2/-3 去重 ----------

    @Test
    void duplicateTxnNamesDedupedWithNumberSuffixes() throws Exception {
        long id = openrestyInstance("重名挡板", "events {}");
        luaRule(id, "查询", "ngx.say(1)", 1);
        luaRule(id, "查询", "ngx.say(2)", 1);
        luaRule(id, "查询", "ngx.say(3)", 1);

        Map<String, Object> result = data(new MockTxnPackage().handle(packContext(id)));
        Map<String, String> entries = unzip((String) result.get("content"));
        assertTrue(entries.keySet().equals(new TreeSet<>(Set.of(
                        "conf/nginx.conf", "lua/查询.lua", "lua/查询-2.lua", "lua/查询-3.lua"))),
                "重名交易应 -2/-3 去重（40 册 §十四.4），实际：" + entries.keySet());
        assertEquals(3, result.get("txnCount"));
    }

    // ---------- ③ conf 未保存 1001 / 全空 1004 ----------

    @Test
    void emptyConfRejectsPackagingWith1001() {
        long id = openrestyInstance("没conf挡板", null);
        luaRule(id, "查询", "ngx.say(1)", 1);
        assertEquals(1001, code(new MockTxnPackage().handle(packContext(id))),
                "nginx.conf 未保存 ⇒ 1001 拒绝打包（平台不生成 conf，40 册 §四）");

        long blank = openrestyInstance("空白conf挡板", "   ");
        luaRule(blank, "查询", "ngx.say(1)", 1);
        assertEquals(1001, code(new MockTxnPackage().handle(packContext(blank))),
                "conf 只有空白等同未保存");
    }

    @Test
    void allBlankScriptRulesRejectWith1004() {
        long id = openrestyInstance("全空挡板", "events {}");
        luaRule(id, "空脚本", null, 1);
        luaRule(id, "空脚本2", "  ", 1);
        assertEquals(1004, code(new MockTxnPackage().handle(packContext(id))),
                "启用规则全空 ⇒ 1004（同 disguiser 无规则口径）");
    }

    // ---------- ④ 闸门语言分发（40 册 §八）----------

    @Test
    void luaScriptSavesOnOpenrestyWithoutExecuteContract() {
        long id = openrestyInstance("lua挡板", "events {}");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "下单查询");
        body.put("path", "/api/order/query");
        body.put("scriptMode", 1);
        body.put("scriptBody", "ngx.status = 200\\nngx.say('ok')");
        assertEquals(0, code(new MockRuleHandler().handle(ruleContext("POST", id, body))),
                "lua 没有 execute——EXECUTE_MISSING 收窄为 groovy 后不应误拦（此前 language=* 时 lua 根本存不了）");
    }

    @Test
    void groovyScriptStillRequiresExecuteOnDisguiser() {
        long id = disguiserInstance("groovy挡板");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "下单查询");
        body.put("path", "/api/order/query");
        body.put("scriptMode", 1);
        body.put("scriptBody", "response.status(200).body('{}')");
        Object envelope = new MockRuleHandler().handle(ruleContext("POST", id, body));
        assertEquals(1001, code(envelope),
                "disguiser 实例行为不变：groovy 仍须定义 execute（契约入口）");
        assertTrue(message(envelope).contains("EXECUTE_MISSING"),
                "拒绝原因应是契约规则：" + message(envelope));
    }


    @Test
    void dangerousLuaStillBlockedOnOpenresty() {
        long id = openrestyInstance("危险挡板", "events {}");
        // 保存闸：L1 风险规则 language=* 对 lua 照拦（os.execute 在危险名单里）
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "危险交易");
        body.put("scriptMode", 1);
        body.put("scriptBody", "os.execute('ls')");
        assertEquals(1001, code(new MockRuleHandler().handle(ruleContext("POST", id, body))),
                "lua 的危险 API 照拦（L1 全语言规则不受收窄影响）");

        // 打包闸：绕过保存口直接写库的脚本，打包是最后一道闸
        luaRule(id, "危险交易", "os.execute('rm -rf /tmp/x')", 1);
        Object pack = new MockTxnPackage().handle(packContext(id));
        assertEquals(1001, code(pack), "打包前再查一遍：危险 lua 阻止打包");
        assertTrue(message(pack).contains("已阻止打包"), "拦截文案：" + message(pack));
    }
}
