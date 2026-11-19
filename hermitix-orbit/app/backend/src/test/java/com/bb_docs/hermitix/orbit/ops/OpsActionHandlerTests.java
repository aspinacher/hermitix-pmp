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
 * 动作库（{@link OpsActionHandler}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉两类行为：**按名幂等补种**内置动作（挡板部署/停止/下发 + 容器形态 + 两条集群探测，共 7 条；
 * 重复打开不重复种、用户改过的不被覆盖），以及走 `{id}` 的增删改守卫（空名 / 空命令 1001、
 * 重名 1005、改不存在 1004）。命令文本本身是数据（改命令不必改代码），故只钉「种子条数与标记」不钉逐字。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class OpsActionHandlerTests {

    private static final String BASE = "/api/v1/ops/actions";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("action.list")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/plugins/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("ops-action-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("action.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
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
    void clean() {
        db.execute("delete from ops_action");
    }

    // ── 内置补种 ────────────────────────────────────────────────────────

    /**
     * **种出来的动作，每列的值都要落在对的列上**（S-234 P3 补）。
     *
     * <p><b>为什么这条必要</b>：{@code action.insertBuiltin} 的 values 里混着**字面量**
     * （{@code '内置'} / {@code null} / {@code 1}）——字面量的**位置**必须与列序对齐。
     * 错位时（列多了一列而字面量没跟着挪）**SQLite 与 MySQL 都不报错**（列数对、类型也宽松），
     * 只有**读出来**才发现：比如 {@code effect} 的值落进了 {@code artifact_id} 列、
     * {@code params} 落进了 {@code effect} 列——**静默的数据错位**，最难查。</p>
     */
    @Test
    void seededActionValuesLandInTheRightColumns() {
        list(listAll());   // 触发种子

        for (Map<String, Object> row : list(listAll())) {
            String code = String.valueOf(row.get("code"));
            // **artifact_id**：内置动作是**通用模板**，不引用具体制品 ⇒ 必须是 null
            assertNull(row.get("artifactId"), "内置动作不该引用制品（artifact_id 应为 null）：" + code);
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
        assertEquals(7, rows.size(), "5 条挡板动作 + 2 条集群探测");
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

        assertEquals(7, list(listAll()).size(), "重复打开不重复种");
    }

    @Test
    void seedKeepsExistingRowUntouched() {
        listAll();
        db.execute("update ops_action set command = '我改过的命令' where name = '挡板停止'");

        assertEquals(7, list(listAll()).size());
        assertEquals("我改过的命令",
                db.one("select command as c from ops_action where name = '挡板停止'").get("c"),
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
    void migratesLegacyBuiltinMockActionToJarParameter() {
        listAll();   // 种出内置动作
        // 改回**老形态**：写死包名，且参数声明里没有 jar
        db.execute("update ops_action set command = ?, stop_command = ?, params = ? where name = ?",
                Arrays.asList(
                        "curl -sf $PLATFORM_URL/api/v1/public/artifacts/{token} -o {workDir}/disguiser.jar && "
                                + "cd {workDir} && nohup java -jar disguiser.jar --port {port} &",
                        "ps -eo pid,args | grep 'disguiser.jar.*{port}' | grep -v grep | awk '{print $1}' | xargs -r kill",
                        "[{\"name\":\"workDir\",\"required\":true}]",
                        "挡板部署"));

        listAll();   // 再走一次：这次应触发迁移

        String command = String.valueOf(db.one(
                "select command as c from ops_action where name = '挡板部署'").get("c"));
        assertTrue(command.contains("{jar}"), "老模板要迁成 {jar} 参数：" + command);
        assertFalse(command.contains("disguiser.jar"), "迁完不该再有写死的包名：" + command);
        String params = String.valueOf(db.one(
                "select params as p from ops_action where name = '挡板部署'").get("p"));
        assertTrue(params.contains("\"jar\""), "参数声明里要补上 jar：" + params);
    }

    /**
     * 迁移**不碰用户改过的内置动作**——判据是「命令里还含写死的包名」，
     * 用户改过（不含那个串）就不动。
     */
    @Test
    void migrationLeavesUserEditedBuiltinAlone() {
        listAll();
        db.execute("update ops_action set command = '我自己写的启动命令' where name = '挡板部署'");

        listAll();

        assertEquals("我自己写的启动命令",
                db.one("select command as c from ops_action where name = '挡板部署'").get("c"),
                "用户改过的内置动作不该被迁移覆盖（命令是数据，改命令不必改代码）");
    }

    // ── 单体读 ──────────────────────────────────────────────────────────

    /**
     * 挡板运行时**由实例选**（S-218）：命令模板里的包名必须是**参数** {@code {jar}}，
     * 不能写死 {@code disguiser.jar}。
     *
     * <p>**为什么钉这条**：写死包名的话，「换一种挡板实现」在数据层做得到（实例有
     * {@code deployArtifactId}）、在命令层却做不成——拉下来的是 disguiser.jar、
     * 起的也只认它，用户选了别的包也没用。参数化之后，实例选哪个包就拉哪个、起哪个。</p>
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
        assertFalse(row.containsKey("updateTime"), "详情不暴露 updateTime（与 SQL 选择列一致）");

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
     *
     * <p>钉三件事：① 不填 ⇒ 缺省 {@code SHELL}（**存量动作零行为变化**）；
     * ② 填了就存下来；③ **不认识的值回落 SHELL**（不静默存成别的类型）。</p>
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
     * 改不存在的动作、或改名撞上别的动作名，都必须**报错**——与新建同口径。
     * 修前 `save(id!=null)` 既不查行是否存在、也不查重名：PUT 一个不存在的 id 回 `{saved:true}`
     * （凭空「成功」），把 A 改名成 B 的名字则静默造出重名（动作库按名被编排引用，重名即歧义）（S-205）。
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
        assertNull(db.one("select id from ops_action where id = ?", List.of(id)), "行已删");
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
        return ((Number) db.one("select id from ops_action where name = ?", List.of(name)).get("id"))
                .longValue();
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
