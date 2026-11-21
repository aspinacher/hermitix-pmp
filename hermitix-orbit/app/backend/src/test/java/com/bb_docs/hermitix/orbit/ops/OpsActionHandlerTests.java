package com.bb_docs.hermitix.orbit.ops;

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
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **动作库**（{@link OpsActionHandler}）处理器层用例：真 H2 + 真 SQL 目录，直调 handler。
 *
 * <p>S-309 R3-2：存储切 **ActionTemplate 资源**（ops_resource 单表，spec/labels JSON 拆装在
 * handler 侧）——夹具跑 ops V1+V2+V4 真迁移建表；直读库的断言改读 ops_resource 的 spec。
 * 对外 API 的响应形状与旧 ops_action 时代逐字段一致（前端零改动）。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class OpsActionHandlerTests {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BASE = "/api/v1/ops/actions";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("action.list")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/modules/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("ops-action-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("action.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        // S-309 R3-2：V2 引用 executor_node（Machine 迁移源），V4 引用 ops_action（全字段重同步）
        database.runScript(Files.readString(
                Path.of("app/modules/executor/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/ops/db/migration/V2__resource_model.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/ops/db/migration/V4__action_template_full.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from ops_resource where kind = 'ActionTemplate'");
    }

    // ── 内置补种 ────────────────────────────────────────────────────────

    /**
     * **种出来的动作，每个字段的值都要落在对的字段上**（S-234 P3 补）。
     * 存储换 ActionTemplate 资源后，错位风险从「SQL 列错位」变成「flatten 映射错位」——
     * 这条断言原样保留，钉的还是同一类静默错位。
     */
    @Test
    void seededActionValuesLandInTheRightColumns() {
        list(listAll());   // 触发种子

        for (Map<String, Object> row : list(listAll())) {
            String code = String.valueOf(row.get("code"));
            // **artifactId**：内置动作是**通用模板**，不引用具体制品 ⇒ 必须是 null
            assertNull(row.get("artifactId"), "内置动作不该引用制品（artifactId 应为 null）：" + code);
            // **effect**：START / STOP / NONE —— 不能是参数声明那种 JSON 串
            String effect = String.valueOf(row.get("effect"));
            assertTrue("START".equals(effect) || "STOP".equals(effect) || "NONE".equals(effect),
                    "动作「" + code + "」的 effect 应是 START/STOP/NONE，实际：" + effect);
            // **params**：参数声明（JSON 数组），不是 effect 那种短码
            String params = String.valueOf(row.get("params"));
            assertTrue(params.startsWith("[") || params.equals("null"),
                    "动作「" + code + "」的 params 应是 JSON 数组（错位时会变成 effect 的值）：" + params);
            // **interpreter**：SHELL / BASH / …，不能是命令文本
            String interpreter = String.valueOf(row.get("interpreter"));
            assertTrue(interpreter.matches("[A-Z]+"),
                    "动作「" + code + "」的 interpreter 应是解释器码，实际：" + interpreter);
        }
    }

    @Test
    void listSeedsBuiltinsIdempotently() {
        List<Map<String, Object>> rows = list(listAll());
        assertEquals(9, rows.size(), "5 条挡板动作 + 2 条集群探测 + 2 条引擎装机");
        assertTrue(rows.stream().allMatch(row -> "内置".equals(row.get("category"))), "都打「内置」标记");
        List<String> names = rows.stream().map(row -> String.valueOf(row.get("name"))).toList();
        assertTrue(names.containsAll(List.of("挡板部署", "挡板停止", "挡板下发",
                "挡板部署(容器)", "挡板停止(容器)")), "五种挡板动作：" + names);
        assertTrue(names.contains("探测容器端点(docker)") && names.contains("探测容器集群(kubectl)"),
                "两条集群探测：" + names);
        long checkKind = rows.stream().filter(row -> "CHECK".equals(row.get("kind"))).count();
        assertEquals(2, checkKind, "CHECK 类只有两条");
        assertTrue(rows.stream().filter(row -> "DEPLOY".equals(row.get("kind")))
                .allMatch(row -> row.get("command") != null && !String.valueOf(row.get("command")).isBlank()),
                "DEPLOY 动作都带命令文本");

        assertEquals(9, list(listAll()).size(), "重复打开不重复种");
    }

    @Test
    void seedKeepsExistingRowUntouched() throws Exception {
        listAll();
        patchSpec("挡板停止", "command", "我改过的命令");

        assertEquals(9, list(listAll()).size());
        assertEquals("我改过的命令", specByName("挡板停止").get("command"),
                "已存在的内置不被补种覆盖（命令是数据，改命令不必改代码）");
    }

    /**
     * **老库迁移**（S-218）：内置动作里写死 {@code disguiser.jar} 的老模板，要被换成参数
     * {@code {jar}}——否则「换一种挡板实现」在老部署上永远做不成。
     *
     * <p>模拟老库：先种出内置动作，再把命令**改回**老形态（写死包名），然后重新触发补种
     * （走真实路径，不直接调私有方法）。</p>
     */
    @Test
    void migratesLegacyBuiltinMockActionToJarParameter() throws Exception {
        listAll();   // 种出内置动作
        // 改回**老形态**：写死包名，且参数声明里没有 jar
        patchSpec("挡板部署", "command",
                "curl -sf $PLATFORM_URL/api/v1/public/artifacts/{token} -o {workDir}/disguiser.jar && "
                        + "cd {workDir} && nohup java -jar disguiser.jar --port {port} &");
        patchSpec("挡板部署", "stopCommand",
                "ps -eo pid,args | grep 'disguiser.jar.*{port}' | grep -v grep | awk '{print $1}' | xargs -r kill");
        patchSpec("挡板部署", "params", "[{\"name\":\"workDir\",\"required\":true}]");

        listAll();   // 再走一次：这次应触发迁移

        String command = String.valueOf(specByName("挡板部署").get("command"));
        assertTrue(command.contains("{jar}"), "老模板要迁成 {jar} 参数：" + command);
        assertFalse(command.contains("disguiser.jar"), "迁完不该再有写死的包名：" + command);
        String params = String.valueOf(specByName("挡板部署").get("params"));
        assertTrue(params.contains("\"jar\""), "参数声明里要补上 jar：" + params);
    }

    /**
     * 迁移**不碰用户改过的内置动作**——判据是「命令里还含写死的包名」，
     * 用户改过（不含那个串）就不动。
     */
    @Test
    void migrationLeavesUserEditedBuiltinAlone() throws Exception {
        listAll();
        patchSpec("挡板部署", "command", "我自己写的启动命令");

        listAll();

        assertEquals("我自己写的启动命令", specByName("挡板部署").get("command"),
                "用户改过的内置动作不该被迁移覆盖（命令是数据，改命令不必改代码）");
    }

    // ── 单体读 ──────────────────────────────────────────────────────────

    /**
     * 挡板运行时**由实例选**（S-218）：命令模板里的包名必须是**参数** {@code {jar}}，
     * 不能写死 {@code disguiser.jar}。
     */
    @Test
    void mockDeployUsesJarParameterNotHardcodedName() {
        Map<String, Object> deploy = data(callType("GET", anyBuiltinId("挡板部署")));
        String command = String.valueOf(deploy.get("command"));
        assertTrue(command.contains("{jar}"), "部署命令要用 {jar} 参数：" + command);
        assertFalse(command.contains("disguiser.jar"), "命令里不该再写死 disguiser.jar：" + command);

        Map<String, Object> stop = data(callType("GET", anyBuiltinId("挡板停止")));
        assertTrue(String.valueOf(stop.get("command")).contains("{jar}"),
                "停止命令也要按同一个包名找进程：" + stop.get("command"));

        // 参数声明里要有 jar，且**非必填**（老编排没传这个参数时按原样跑）
        String params = String.valueOf(deploy.get("params"));
        assertTrue(params.contains("\"jar\""), "参数声明里要有 jar：" + params);
        assertTrue(params.contains("\"required\":false"), "jar 不能必填（老编排没传）：" + params);
    }

    @Test
    void detailReturnsRowAndRejectsMissing() {
        long id = anyBuiltinId("挡板部署");

        Map<String, Object> row = data(callType("GET", id));
        assertEquals("挡板部署", row.get("name"));
        assertEquals("DEPLOY", row.get("kind"));
        assertNotNull(row.get("params"), "动作带参数声明");
        assertFalse(row.containsKey("updateTime"), "详情不暴露 updateTime（与响应形状一致）");

        assertEquals(1004, code(callType("GET", 999999L)));
    }

    // ── 新建 ────────────────────────────────────────────────────────────

    @Test
    void createValidatesNameAndCommand() {
        assertEquals(1001, code(save("POST", null, Map.of("name", "  ", "command", "echo x"))), "空名");
        assertEquals(1001, code(save("POST", null, Map.of("name", "甲", "command", "  "))), "空命令");

        create(Map.of("name", "甲", "command", "echo a"));
        assertEquals(1005, code(save("POST", null, Map.of("name", "甲", "command", "echo b"))), "同名已存在");
    }

    @Test
    void createStoresFieldsAndDefaultsKind() {
        long id = create(Map.of(
                "name", "自定义检查",
                "command", "uptime",
                "description", "看负载",
                "defaultPort", 8080,
                "params", List.of(Map.of("name", "workDir", "required", true))));

        Map<String, Object> row = data(callType("GET", id));
        assertEquals("自定义检查", row.get("name"));
        assertEquals("COMMAND", row.get("kind"), "kind 缺省 COMMAND");
        assertNull(row.get("category"), "自建动作无「内置」标记");
        assertEquals(8080, ((Number) row.get("defaultPort")).intValue());
        assertTrue(String.valueOf(row.get("params")).contains("workDir"), "参数声明原样存下");
    }

    /**
     * **脚本类型**（S-227）：落库 + 归一化。
     * 钉三件事：① 不填 ⇒ 缺省 SHELL；② 填了就存下来；③ 不认识的值**原样存下**。
     */
    @Test
    void interpreterIsStoredAndNormalized() {
        long def = create(Map.of("name", "默认解释器", "command", "echo x"));
        assertEquals("SHELL", data(callType("GET", def)).get("interpreter"),
                "不填 ⇒ SHELL（存量动作零行为变化）");

        long py = create(Map.of("name", "Python 脚本", "command", "print(1)", "interpreter", "PYTHON"));
        assertEquals("PYTHON", data(callType("GET", py)).get("interpreter"), "填了就存下来");

        long lower = create(Map.of("name", "小写 python", "command", "print(1)", "interpreter", "python"));
        assertEquals("PYTHON", data(callType("GET", lower)).get("interpreter"), "大小写不敏感（归一化成大写）");

        long bogus = create(Map.of("name", "不认识的类型", "command", "echo x", "interpreter", "RUBY"));
        assertEquals("RUBY", data(callType("GET", bogus)).get("interpreter"),
                "不认识的类型**原样存下**（解释器清单是数据，用户可自己加）——"
                + "执行时若表里没它，报**明确错误**，不偷偷回落 SHELL");
    }

    // ── 修改 ────────────────────────────────────────────────────────────

    @Test
    void updateAppliesToExistingRow() {
        long id = create(Map.of("name", "旧动作", "command", "echo old"));

        assertEquals(1001, code(save("PUT", id, Map.of("name", "", "command", "echo x"))), "改名成空 → 1001");
        assertTrue(data(save("PUT", id, Map.of("name", "新动作", "command", "echo new", "kind", "CHECK")))
                .containsKey("id"));

        Map<String, Object> row = data(callType("GET", id));
        assertEquals("新动作", row.get("name"));
        assertEquals("echo new", row.get("command"), "命令一并改掉");
        assertEquals("CHECK", row.get("kind"));
    }

    /**
     * 改不存在的动作、或改名撞上别的动作名，都必须**报错**——与新建同口径（S-205）。
     */
    @Test
    void updateRejectsMissingRowAndDuplicateName() {
        long b = create(Map.of("name", "乙", "command", "echo b"));
        create(Map.of("name", "甲", "command", "echo a"));

        assertEquals(1004, code(save("PUT", 999999L, Map.of("name", "x", "command", "echo x"))),
                "改不存在的动作 → 1004（不是静默 saved）");
        assertEquals(1005, code(save("PUT", b, Map.of("name", "甲", "command", "echo b"))),
                "改名撞已有动作名 → 1005");
        // 改回自己原名不算冲突
        assertTrue(data(save("PUT", b, Map.of("name", "乙", "command", "echo b2"))).containsKey("id"),
                "名字不变不与自己冲突");
    }

    @Test
    void updateWithoutIdRejected() {
        assertEquals(1001, code(call("PUT", BASE, null, null, Map.of("name", "x", "command", "echo x"))));
    }

    // ── 删除 ────────────────────────────────────────────────────────────

    @Test
    void deleteRemovesRowIdempotently() {
        long id = create(Map.of("name", "待删", "command", "echo x"));

        assertEquals(Boolean.TRUE, data(callType("DELETE", id)).get("deleted"));
        assertNull(db.one("select id from ops_resource where kind = 'ActionTemplate' and id = ?", List.of(id)),
                "行已删");
        assertEquals(Boolean.TRUE, data(callType("DELETE", 999999L)).get("deleted"), "删不存在也回成功（幂等清理）");
        assertEquals(1001, code(call("DELETE", BASE, null, null, null)), "无 id → 1001");
    }

    @Test
    void unsupportedMethodRejected() {
        assertEquals(405, code(call("PATCH", BASE, null, null, null)));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Object save(String method, Long id, Map<String, Object> body) {
        return call(method, id == null ? BASE : BASE + "/" + id, id == null ? null : "id", id, body);
    }

    private static long create(Map<String, Object> body) {
        Object raw = save("POST", null, body);
        Map<String, Object> out = data(raw);
        if (out == null || !out.containsKey("id")) {
            throw new AssertionError("创建应成功，实际信封：" + raw);
        }
        return ((Number) out.get("id")).longValue();
    }

    private static Object callType(String method, long id) {
        return call(method, BASE + "/" + id, "id", id, null);
    }

    private static Object listAll() {
        return call("GET", BASE, null, null, null);
    }

    private static long anyBuiltinId(String name) {
        listAll();
        return ((Number) db.one("select id from ops_resource where kind = 'ActionTemplate' and name = ?",
                List.of(name)).get("id")).longValue();
    }

    private static Object call(String method, String path, String varName, Object varValue,
                               Map<String, Object> body) {
        ScriptContext context = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.path = path;
        request.pathVars = new LinkedHashMap<>();
        if (varName != null) {
            request.pathVars.put(varName, String.valueOf(varValue));
        }
        if (body != null) {
            request.body = new LinkedHashMap<>(body);
        }
        context.request = request;
        return new OpsActionHandler().handle(context);
    }

    /** S-309 R3-2：动作行住在 ops_resource（spec JSON，H2 读回 byte[]/字符串都认）。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> specByName(String name) throws Exception {
        Object raw = db.one("select spec as s from ops_resource where kind = 'ActionTemplate' and name = ?",
                List.of(name)).get("s");
        String text = raw instanceof byte[] bytes ? new String(bytes, StandardCharsets.UTF_8) : String.valueOf(raw);
        return JSON.readValue(text, Map.class);
    }

    /** 直改某动作的 spec 字段（模拟用户改库 / 老形态数据）。 */
    private static void patchSpec(String name, String key, String value) throws Exception {
        Map<String, Object> spec = specByName(name);
        spec.put(key, value);
        db.execute("update ops_resource set spec = ? where kind = 'ActionTemplate' and name = ?",
                List.of(JSON.writeValueAsString(spec), name));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> env(Object raw) {
        return (Map<String, Object>) raw;
    }

    private static int code(Object raw) {
        Object code = env(raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) env(raw).get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object raw) {
        return (List<Map<String, Object>>) env(raw).get("data");
    }
}
