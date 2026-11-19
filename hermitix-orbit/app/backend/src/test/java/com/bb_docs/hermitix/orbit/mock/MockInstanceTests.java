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
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 挡板实例 / 规则 / 打包（S-92）：**disguiser 挡板的管理台 + 配置台**的单元与打包验证——
 * 实例台账 CRUD、规则 CRUD、{@link MockTxnPackage} 把一个**实例**的规则打成
 * disguiser 认识的 zip（根层即各交易目录）。
 *
 * <p>用**真 SQLite + 真处理器 + 真 SQL 目录**跑（与其它插件单测同法）。</p>
 *
 * @author aspinacher
 * @since 2026-10-15（2026-10-25 S-92 重构为按实例）
 */
class MockInstanceTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("mock.instance.list")) {
            SqlCatalog.loadText("mock", Files.readString(
                    Path.of("app/plugins/mock/sql/mock.sql"), StandardCharsets.UTF_8));
        }
        // P5/S-215 池合并：成员校验读 ops_pool_node → ops 的 schema 与 SQL 目录也要装
        if (!SqlCatalog.keys().contains("pool.list")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/plugins/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("mock-instance-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("mock.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/mock/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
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
        db.execute("delete from ops_pool_node");
        db.execute("delete from ops_pool_sched");
        db.execute("delete from ops_pool");
    }

    private static long instance(String name) {
        return db.insert("insert into mock_instance (name, system_code, project_id, node_id, http_port, "
                        + "work_dir, deploy_artifact_id, external, status, description, create_time, "
                        + "update_time, is_deleted) values (?, null, null, null, 11000, null, null, 0, "
                        + "'UNKNOWN', null, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)",
                java.util.Arrays.asList(name));
    }

    private static void rule(long instanceId, String name, String method, String path, int status, String respBody) {
        db.insert("insert into mock_rule (instance_id, name, method, path, resp_status, resp_headers, "
                        + "resp_body, delay_ms, enabled, order_index, create_time, update_time, is_deleted) "
                        + "values (?, ?, ?, ?, ?, null, ?, 0, 1, 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)",
                java.util.Arrays.asList(instanceId, name, method, path, status, respBody));
    }

    private ScriptContext context(String method, Map<String, String> pathVars, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.pathVars = pathVars == null ? new LinkedHashMap<>() : pathVars;
        request.body = body == null ? new LinkedHashMap<>() : body;
        ctx.request = request;
        return ctx;    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    /**
     * GET **实例列表**：信封 data 是 {@code {list, total}}（S-225 起分页）。
     *
     * <p><b>形状变了</b>：此前是**裸数组**（`data` 直接就是行数组），
     * 改成 `ctx.db.page(...)` 后是 {@code {list,total}}——与平台多数列表接口同形。</p>
     */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object envelope) {
        Map<String, Object> data = data(envelope);
        return (List<Map<String, Object>>) data.get("list");
    }

    /**
     * GET **规则列表**（{@code /instances/{id}/rules}）：仍是**裸数组**。
     *
     * <p><b>两个列表接口形状不同</b>——正是记忆里那条「列表接口形状不统一」的坑。
     * 规则列表没加分页（一个实例的交易数有限），故保持原样。</p>
     */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> ruleRows(Object envelope) {
        return (List<Map<String, Object>>) ((Map<String, Object>) envelope).get("data");
    }

    /** 列表的**总数**（分页用）。 */
    @SuppressWarnings("unchecked")
    private static int total(Object envelope) {
        Map<String, Object> data = data(envelope);
        return ((Number) data.get("total")).intValue();
    }

    /**
     * 解 zip：entry 名 → 文本内容。
     *
     * <p>脚本模式用例要看「打包后的 main.groovy 是用户脚本文本原样」——
     * 那要读 zip 内容，故这个辅助留在本类（打包的**产物形状**用例已拆到
     * {@link MockTxnPackageTests}，那边也有一份）。</p>
     */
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

    private static int code(Object envelope) {
        return (Integer) ((Map<?, ?>) envelope).get("code");
    }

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
    private static Map<String, Object> instanceBody(String name, Object projectId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("httpPort", 11000);
        body.put("nodeId", 7);
        if (projectId != null) {
            body.put("projectId", projectId);
        }
        return body;
    }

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
