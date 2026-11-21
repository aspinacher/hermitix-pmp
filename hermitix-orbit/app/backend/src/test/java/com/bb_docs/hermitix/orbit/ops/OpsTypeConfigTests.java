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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **类型清单数据化**（S-227）的验证：设备类型的「本机同步执行」标志 + 脚本解释器清单。
 *
 * <p><b>为什么这两件事要一起测</b>：它们是同一类问题——
 * 「**类型清单归数据管，不归代码管**」。此前：</p>
 * <ul>
 *   <li>「本机同步执行」靠代码里写死的白名单（{@code LOCAL_ACCESSES = {"LOCAL"}}）——
 *       用户自定义一种接入方式后平台**不认**；</li>
 *   <li>脚本解释器靠代码里写死的五种（{@code INTERPRETERS}）——
 *       加一种解释器要改代码重新发版。</li>
 * </ul>
 *
 * <p>现在两者都**随表声明**：设备类型加 {@code local_exec} 列；解释器清单独立成表
 * {@code ops_interpreter}（含**命令模板**）。</p>
 *
 * @author aspinacher
 * @since 2026-11-09
 */
class OpsTypeConfigTests {

    private static final String TYPES = "/api/v1/ops/device-types";
    private static final String INTERPRETERS = "/api/v1/ops/interpreters";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("deviceType.list")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/modules/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("ops-type-config-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("ops.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void freshScope() {
        db.execute("delete from ops_interpreter");
        db.execute("delete from ops_device_type");
        db.execute("delete from ops_node");
    }

    private ScriptContext ctx() {
        return new ScriptContext(db);
    }

    private Object call(String method, String path, Map<String, Object> body) {
        return callWith(method, path, body, new OpsDeviceTypeHandler());
    }

    private Object callInterpreter(String method, String path, Map<String, Object> body) {
        return callWith(method, path, body, new OpsInterpreterHandler());
    }

    /**
     * 直调处理器（**不经 Router**）。
     *
     * <p>⚠️ <b>路径里的 {@code {id}} 要自己填进 {@code pathVars}</b>：处理器判
     * 「有无 id」看的是 {@code pathVars}（不是 path 字符串）——
     * 只设 path 的话 GET 会走**列表**分支（返回数组），单测就会拿到
     * 「ClassCast: ArrayList 不能转 Map」。</p>
     */
    private Object callWith(String method, String path, Map<String, Object> body, Object handler) {
        ScriptContext context = ctx();
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.path = path;
        request.body = body == null ? new LinkedHashMap<>() : body;
        // 路径末段若是数字 ⇒ 当作 id 填进 pathVars（与 Router 的匹配同口径）
        String tail = path.substring(path.lastIndexOf('/') + 1);
        if (!tail.isEmpty() && Character.isDigit(tail.charAt(0))) {
            request.pathVars = Map.of("id", tail);
        }
        context.request = request;
        return ((com.bb_docs.hermitix.orbit.spi.ApiHandler) handler).handle(context);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object envelope) {
        return (List<Map<String, Object>>) ((Map<String, Object>) envelope).get("data");
    }

    private static int code(Object envelope) {
        Object value = ((Map<?, ?>) envelope).get("code");
        return value == null ? 0 : ((Number) value).intValue();
    }

    // ---------- 设备类型：本机同步执行标志 ----------

    /**
     * 设备类型**自己声明**「本机同步执行」（S-227）。
     *
     * <p>此前这个判据写死在代码里（{@code LOCAL_ACCESSES}）——用户自定义一种接入方式后
     * 平台不认。现在是**类型的属性**。</p>
     */
    @Test
    void deviceTypeDeclaresLocalExecItself() {
        Map<String, Object> created = data(call("POST", TYPES, Map.of(
                "name", "自定义本机型", "domain", "PERF", "access", "MY_LOCAL",
                "localExec", true, "paramSchema", "{}")));
        assertNotNull(created.get("id"), "创建应成功");

        Map<String, Object> row = data(call("GET", TYPES + "/" + created.get("id"), null));
        assertEquals(1, ((Number) row.get("localExec")).intValue(), "标志存下来了");
        assertEquals("MY_LOCAL", row.get("access"), "**自定义接入方式也认**（不再只有内置那几种）");
    }

    /** 内置类型种子带**正确的本机标志**：只有「平台本机」是本机同步。 */
    @Test
    void builtinDeviceTypesCarryTheRightLocalFlag() {
        List<Map<String, Object>> types = rows(call("GET", TYPES, null));
        Map<String, Object> local = types.stream()
                .filter(row -> "平台本机".equals(row.get("name"))).findFirst().orElseThrow();
        Map<String, Object> agent = types.stream()
                .filter(row -> "执行机".equals(row.get("name"))).findFirst().orElseThrow();
        assertEquals(1, ((Number) local.get("localExec")).intValue(), "平台本机 ⇒ 本机同步");
        assertEquals(0, ((Number) agent.get("localExec")).intValue(), "执行机 ⇒ 走 agent");
    }

    /** 执行链按**类型声明的标志**判本机（不是按接入方式名）。 */
    @Test
    void executionPathReadsTheTypeDeclaredFlag() {
        db.execute("insert into ops_device_type (name, domain, access, local_exec, param_schema, builtin, "
                        + "description, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                List.of("自定义本机", "PERF", "MY_LOCAL", 1, "{}", 0, "测试用", "1", "1"));
        db.execute("insert into ops_node (name, device_type, tags, status, create_time) values (?, ?, ?, ?, ?)",
                List.of("self", "自定义本机", "", "ONLINE", "1"));

        List<Map<String, Object>> nodes = ctx().db.list("select n.id, n.name, t.access, "
                + "t.local_exec as \"localExec\" from ops_node n "
                + "left join ops_device_type t on t.name = n.device_type");
        Map<String, Object> self = nodes.get(0);
        assertTrue(OpsSupport.isLocal(self), "类型声明了本机同步 ⇒ 认（哪怕接入方式是自定义的）");
    }

    // ---------- 脚本解释器：清单数据化 ----------

    /** 内置解释器按 code 幂等补种。 */
    @Test
    void builtinInterpretersAreSeededIdempotently() {
        List<Map<String, Object>> first = rows(callInterpreter("GET", INTERPRETERS, null));
        List<Map<String, Object>> second = rows(callInterpreter("GET", INTERPRETERS, null));
        assertEquals(first.size(), second.size(), "再读一次不重复种");
        assertTrue(first.stream().anyMatch(row -> "PYTHON".equals(row.get("code"))), "内置有 PYTHON");
        assertTrue(first.stream().anyMatch(row -> "GROOVY".equals(row.get("code"))), "内置有 GROOVY");
    }

    /**
     * **用户自己加一种解释器**（S-227 的核心价值）：加一行数据即可，
     * **不必改代码重新发版**。
     */
    @Test
    void customInterpreterIsJustData() {
        Map<String, Object> created = data(callInterpreter("POST", INTERPRETERS, Map.of(
                "code", "ruby", "name", "Ruby 脚本", "extension", ".rb",
                "command", "ruby {file}", "description", "用户自己加的")));
        assertNotNull(created.get("id"), "创建应成功");

        Map<String, Object> row = data(callInterpreter("GET", INTERPRETERS + "/" + created.get("id"), null));
        assertEquals("RUBY", row.get("code"), "标识归一化成大写");
        assertEquals(".rb", row.get("extension"));
        assertEquals("ruby {file}", row.get("command"), "**命令模板原样存下**（含 {file} 占位符）");
    }

    /** 命令模板**必须**有 {@code {file}} 占位符——否则脚本路径没地方插。 */
    @Test
    void commandTemplateMustHaveFilePlaceholder() {
        assertEquals(1001, code(callInterpreter("POST", INTERPRETERS, Map.of(
                "code", "BAD", "name", "缺占位符", "command", "run-me"))),
                "命令模板里没有 {file} ⇒ 1001（不然执行时拿一条没有脚本路径的命令去跑）");
    }

    /** 同名解释器不可重复建。 */
    @Test
    void duplicateInterpreterCodeRejected() {
        callInterpreter("POST", INTERPRETERS, Map.of("code", "NODE", "name", "Node", "command", "node {file}"));
        assertEquals(1005, code(callInterpreter("POST", INTERPRETERS, Map.of(
                "code", "node", "name", "又一个", "command", "node {file}"))), "同名（大小写不敏感）⇒ 1005");
    }

    /** 内置解释器不可删（动作库在用它们）。 */
    @Test
    void builtinInterpreterCannotBeDeleted() {
        List<Map<String, Object>> types = rows(callInterpreter("GET", INTERPRETERS, null));
        Map<String, Object> python = types.stream()
                .filter(row -> "PYTHON".equals(row.get("code"))).findFirst().orElseThrow();

        ScriptContext context = ctx();
        ServerRequest request = new ServerRequest();
        request.method = "DELETE";
        request.pathVars = Map.of("id", String.valueOf(python.get("id")));
        context.request = request;
        assertEquals(1005, code(new OpsInterpreterHandler().handle(context)), "内置解释器不可删 ⇒ 1005");
    }
}
