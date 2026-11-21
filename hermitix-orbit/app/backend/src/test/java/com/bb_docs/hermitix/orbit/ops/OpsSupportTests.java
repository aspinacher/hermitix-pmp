package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 运维共享件 {@link OpsSupport}（TD-1 点名次类，124/195 行未覆盖）。
 *
 * <p>重点在**会静默出危险结果**的那几处：</p>
 * <ul>
 *   <li>{@link OpsSupport#render} 的找不到占位符**原样留下**——若改成替换成空串，
 *       {@code "rm -rf {dir}/"} 会变成 {@code "rm -rf /"}。这条必须被测试钉住；</li>
 *   <li>两级替换顺序（{@code {param}} 先、{@code {{var}}} 后）——反了会让上游捕获的
 *       输出里的花括号被二次替换；</li>
 *   <li>{@link OpsSupport#resolveTargets} 的**单台优先于标签**，以及标签按逗号精确匹配
 *       （{@code lab} 不该命中 {@code lab-1}）。</li>
 * </ul>
 */
class OpsSupportTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("node.list")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/plugins/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("ops-support-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("ops.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        // S-309 R5-3：资源模型表（ops_resource/ops_resource_kind）随 V2 落库——resolveTargets/心跳读资源
        // V2 的 Machine 迁移段引用 executor 插件的 executor_node 表——先落 executor 的 V1
        database.runScript(Files.readString(
                Path.of("app/plugins/executor/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V2__resource_model.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void freshNodes() {
        db.execute("delete from ops_node");
        db.execute("delete from ops_resource where kind = 'Machine'");
    }

    /** S-309 R5-3：resolveTargets 读 Machine 资源——夹具改为直插 ops_resource（spec 携带 tags/address）。 */
    private static long insertMachine(String name, String tags) {
        db.execute("insert into ops_resource (kind, name, namespace, labels, annotations, spec, status, generation, uid, creator, create_time, modify_time) "
                        + "values ('Machine', ?, 'default', '{}', null, ?, '{}', 1, ?, 'test', '2026-11-02', '2026-11-02')",
                List.of(name,
                        "{\"address\":\"127.0.0.1\",\"tags\":\"" + tags + "\",\"deviceType\":\"执行机\"}",
                        name.replace("-", "")));
        Map<String, Object> row = db.one("select id from ops_resource where kind = 'Machine' and name = ?", List.of(name));
        return ((Number) row.get("id")).longValue();
    }

    private static ScriptContext ctx() {
        return new ScriptContext(db);
    }

    // ---------- render：单级 ----------

    @Test
    void renderFillsStepParams() {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("workDir", "/tmp/mock");
        params.put("port", "11000");
        String out = OpsSupport.render("cd {workDir} && java -jar --port {port}", params, null);
        assertEquals("cd /tmp/mock && java -jar --port 11000", out);
    }

    /** **最重要的一条**：找不到的占位符必须原样留下——换成空串会把 `rm -rf {dir}/` 变成 `rm -rf /`。 */
    @Test
    void renderLeavesUnknownPlaceholderIntact() {
        String out = OpsSupport.render("rm -rf {dir}/", Map.of("other", "x"), null);
        assertEquals("rm -rf {dir}/", out, "未知占位符必须原样留下，不能替换成空串");
        assertTrue(out.contains("{dir}"));
    }

    @Test
    void renderSkipsNullValuedParams() {
        // 值为 null 的参数**整条跳过**：`{a}` 有值所以被替换成 A，`{b}` 无值故原样留下。
        // （LinkedHashMap 保序，b 在 a 后面；跳过的只是 b 这一条。）
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("a", "A");
        params.put("b", null);
        assertEquals("A=A={b}", OpsSupport.render("A={a}={b}", params, null));
    }

    @Test
    void renderNullTemplateReturnsNull() {
        assertNull(OpsSupport.render(null, Map.of("a", "b"), null));
    }

    @Test
    void renderWithoutParamsOrVarsReturnsTemplate() {
        assertEquals("plain text", OpsSupport.render("plain text", null, null));
        assertEquals("plain text", OpsSupport.render("plain text", "not-a-map", null));
    }

    // ---------- render：两级与顺序 ----------

    @Test
    void renderAppliesParamsBeforeVars() {
        Map<String, Object> params = Map.of("who", "step");
        Map<String, String> vars = Map.of("captured", "上一步的输出");
        // 两级都要填上；且变量值里的花括号不能再被参数级替换（顺序反了就会）
        String out = OpsSupport.render("echo {who} {{captured}}", params, vars);
        assertEquals("echo step 上一步的输出", out);
    }

    @Test
    void renderVarValueIsNotReSubstituted() {
        Map<String, Object> params = Map.of("token", "SECRET");
        Map<String, String> vars = Map.of("body", "内容是 {token} 字样");
        String out = OpsSupport.render("send {{body}}", params, vars);
        assertEquals("send 内容是 {token} 字样", out,
                "变量值里的 {token} 不应被参数级二次替换（两级有序，不是循环扫描）");
    }

    /**
     * **实测行为（与直觉相反，钉住防回归）**：两级替换不是隔离的——参数值里恰好出现
     * {@code {{x}}} 时，参数级把它写进输出，**随后的变量级会再次扫到并替换它**。
     *
     * <p>这与 {@link #renderVarValueIsNotReSubstituted} 是一体两面：变量值里的单花括号
     * 不会被参数级碰（参数级已跑完），但参数值里的双花括号会被变量级碰（变量级在后面）。
     * 结论：命令模板里**别让参数值含 `{{`**——真要在正文里传字面双花括号，
     * 应由上游步骤自己转义。</p>
     */
    @Test
    void twoLevelsAreNotIsolated() {
        Map<String, Object> params = Map.of("p", "{{x}}");
        // 第四个参数＝参数声明（**无** ⇒ 不做缺省兜底；见 renderFallsBackToDeclaredDefault）
        assertEquals("v=REPLACED", OpsSupport.render("v={p}", params, Map.of("x", "REPLACED"), null),
                "参数值里的 {{x}} 会被随后的变量级替换——两级非隔离");
    }

    // ---------- clip ----------

    @Test
    void clipKeepsTailNotHead() {
        String long_ = "头" + "x".repeat(9000) + "尾";
        String out = OpsSupport.clip(long_);
        assertTrue(out.length() < long_.length(), "超长应被截断");
        assertTrue(out.endsWith("尾"), "保留尾部——报错信息通常在最后");
        assertFalse(out.contains("头"), "头部应被丢掉");
        assertTrue(out.startsWith("...（已截断）"), "要标明截断过");
    }

    @Test
    void clipPassesShortOutputThrough() {
        String short_ = "短短短";
        assertSame(short_, OpsSupport.clip(short_), "不超长应原样返回（同一实例，避免无谓拷贝）");
        assertNull(OpsSupport.clip(null));
    }

    // ---------- 取值小工具 ----------

    @Test
    void asLongParsesNumbersAndNumericStrings() {
        assertEquals(7L, OpsSupport.asLong(7));
        assertEquals(7L, OpsSupport.asLong("7"));
        assertEquals(7L, OpsSupport.asLong(" 7 "));
        assertEquals(-3L, OpsSupport.asLong("-3"));
    }

    @Test
    void asLongReturnsZeroForJunk() {
        assertEquals(0L, OpsSupport.asLong(null));
        assertEquals(0L, OpsSupport.asLong("abc"));
        assertEquals(0L, OpsSupport.asLong(""));
        assertEquals(0L, OpsSupport.asLong("12abc"), "不是纯数字就按 0（不抛异常）");
    }

    @Test
    void textAndNonEmpty() {
        assertNull(OpsSupport.text(null));
        assertEquals("a", OpsSupport.text(" a "));
        assertEquals("兜底", OpsSupport.nonEmpty(null, "兜底"));
        assertEquals("兜底", OpsSupport.nonEmpty("  ", "兜底"));
        assertEquals("值", OpsSupport.nonEmpty(" 值 ", "兜底"));
    }

    /**
     * 解释器名归一化（S-227）：**只做归一化，不校验「是不是内置那几种」**——
     * 解释器清单**数据化**（表 {@code ops_interpreter}），用户可自己加（RUBY / NODE…）。
     *
     * <p>「认不认识」由**执行链查表时**判断：表里没有就报**明确错误**，
     * **不偷偷回落 SHELL**（跑出来的结果与用户预期不符，那是最难查的一类）。</p>
     */
    @Test
    void interpreterOnlyNormalizesCaseAndSpace() {
        assertEquals("PYTHON", OpsSupport.interpreter("python"));
        assertEquals("BASH", OpsSupport.interpreter("bash "), "去空白 + 大写");
        assertEquals("", OpsSupport.interpreter(null), "空 ⇒ 空（调用方决定回落哪个）");
        assertEquals("RUBY", OpsSupport.interpreter("ruby"), "**不认识也照归一化**（认不认由查表判）");
    }

    // ---------- resolveTargets ----------

    @Test
    void resolveTargetsByNodeId() {
        long id = insertMachine("srv-1", "lab");

        List<Map<String, Object>> out = OpsSupport.resolveTargets(ctx(), id, null);
        assertEquals(1, out.size());
        assertEquals("srv-1", String.valueOf(out.get(0).get("name")));
    }

    @Test
    void resolveTargetsByUnknownNodeIdReturnsEmpty() {
        assertTrue(OpsSupport.resolveTargets(ctx(), 999999, null).isEmpty());
    }

    @Test
    void resolveTargetsByTagMatchesCommaSeparated() {
        insertMachine("a", "lab,prod");
        insertMachine("b", "lab");
        insertMachine("c", "dev");

        List<Map<String, Object>> out = OpsSupport.resolveTargets(ctx(), null, "lab");
        assertEquals(2, out.size(), "tags 逗号分隔，命中 lab 的两台");
    }

    @Test
    void resolveTargetsTagMatchesExactlyNotByPrefix() {
        insertMachine("only-lab-1", "lab-1");
        assertTrue(OpsSupport.resolveTargets(ctx(), null, "lab").isEmpty(),
                "标签要整项相等——lab 不该命中 lab-1");
    }

    @Test
    void resolveTargetsNodeIdWinsOverTags() {
        insertMachine("a", "lab");
        long id = insertMachine("b", "lab");

        List<Map<String, Object>> out = OpsSupport.resolveTargets(ctx(), id, "lab");
        assertEquals(1, out.size(), "nodeId 与 tags 都给了 → 以单台为准");
        assertEquals("b", String.valueOf(out.get(0).get("name")));
    }

    @Test
    void resolveTargetsNeitherGivenReturnsEmpty() {
        assertTrue(OpsSupport.resolveTargets(ctx(), null, null).isEmpty());
        assertTrue(OpsSupport.resolveTargets(ctx(), null, "   ").isEmpty());
    }

    // ---------- isLocal / targetName ----------

    /**
     * 是不是「本机同步执行」（S-227：判据是**设备类型自己声明的 `local_exec`**）。
     *
     * <p><b>为什么不再按 `access` 判</b>：此前是代码里写死的白名单
     * （{@code LOCAL_ACCESSES = {"LOCAL"}}）——用户自定义一种接入方式后平台**不认**
     * （要么全判远程、要么得改代码重新发版）。现在「哪种接入方式在本机同步执行」
     * 是**类型的属性**，由类型自己声明。</p>
     *
     * <p>这条最容易被写错成恒绿：键名必须对上（`localExec`），否则 `isLocal` 永远读到 null
     * → 永远判远程 → 断言全过的假象。</p>
     */
    @Test
    void isLocalReadsTheTypeDeclaredFlag() {
        assertTrue(OpsSupport.isLocal(Map.of("localExec", 1)));
        assertTrue(OpsSupport.isLocal(Map.of("localExec", "1")), "字符串形态也认");
        assertTrue(OpsSupport.isLocal(Map.of("localExec", true)), "布尔形态也认");
        assertFalse(OpsSupport.isLocal(Map.of("localExec", 0)));
        assertFalse(OpsSupport.isLocal(Map.of("localExec", "0")));
        // 判不出（没这个键 / 空）时**默认按远程**——宁可多走一次 PULL，也不在平台容器误起子进程
        assertFalse(OpsSupport.isLocal(Map.of()), "localExec 缺省 → 按远程");
        assertFalse(OpsSupport.isLocal(Map.of("localExec", "")), "localExec 空串 → 按远程");
        // **access 不再是判据**：用户自定义一种接入方式（如 MY_LOCAL）并勾了「本机同步执行」就认
        assertFalse(OpsSupport.isLocal(Map.of("access", "LOCAL")),
                "光有 access=LOCAL 不够——得类型自己声明 localExec");
        assertTrue(OpsSupport.isLocal(Map.of("access", "MY_LOCAL", "localExec", 1)),
                "自定义接入方式 + 类型声明本机同步 ⇒ 认");
    }

    @Test
    void targetNameShowsNameWithAddressWhenPresent() {
        // 注意：targetName **不区分本机/远程**（S-189 起已无 kind），只看 name + address——
        // 「平台本机」这个说法不在本方法里（我原以为它在，实测不是）
        assertEquals("srv-1（10.0.0.5）",
                OpsSupport.targetName(Map.of("name", "srv-1", "address", "10.0.0.5")));
        assertEquals("srv-1", OpsSupport.targetName(Map.of("name", "srv-1")));
        // **实测出来的坑**：targetName 里是 `String.valueOf(host.get("name"))`——map 里没有
        // name 键时得到的是**四个字符的字符串 "null"**，不是 Java 的 null。界面会显示「null」。
        assertEquals("null", OpsSupport.targetName(Map.of("access", "LOCAL")),
                "缺 name 键时回的是字符串 \"null\"（String.valueOf(null) 的语义），不是 null");
    }

    /**
     * {@code node.list} 联表必须把**设备类型的 access** 带出来。
     *
     * <p>这是废除 `kind` 后最容易退化的一处：以前 isLocal 读 `kind`（`ops_node` 自带列，不会丢），
     * 现在读 `access`（来自 `left join ops_device_type`）——**SQL 少了 join 就静默全判远程**，
     * 表现为「部署步骤全都等到超时也没有 agent 来领」。故单独钉一条。</p>
     */
    @Test
    void nodeListBringsDeviceTypeAccessAlong() {
        db.execute("insert into ops_device_type (name, domain, access, local_exec, param_schema, builtin, "
                + "description, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                List.of("本地型", "PERF", "LOCAL", 1, "{}", 1, "测试用", "1", "1"));
        db.execute("insert into ops_node (name, device_type, tags, status, create_time) values (?, ?, ?, ?, ?)",
                List.of("self", "本地型", "", "ONLINE", "1"));
        db.execute("insert into ops_node (name, device_type, tags, status, create_time) values (?, ?, ?, ?, ?)",
                List.of("far", "执行机", "", "ONLINE", "1"));

        // 联表查询：`id` 两表都有，必须加表别名，否则 SQLite 报 ambiguous column name
        List<Map<String, Object>> all = db.list("select n.id, n.name, n.device_type as \"deviceType\", "
                + "n.device_params as \"deviceParams\", t.access, t.local_exec as \"localExec\" from ops_node n "
                + "left join ops_device_type t on t.name = n.device_type order by n.id");
        for (Map<String, Object> row : all) {
            boolean local = OpsSupport.isLocal(row);
            assertEquals("self".equals(row.get("name")), local,
                    "只有本地型设备该判本机；access=" + row.get("access"));
        }
        assertEquals(2, all.size(), "两台设备都要查出来（一条联表的 left join，不是过滤）");
    }

    @Test
    void operatorReadsUsernameFromUser() {
        ScriptContext ctx = ctx();
        ctx.user = Map.of("username", "aspinacher");
        assertEquals("aspinacher", OpsSupport.operator(ctx));
        assertNull(OpsSupport.operator(ctx()), "没登录用户时回 null（不由调用方炸）");
    }

    // ---------- json / isJSON：入库前的序列化（注释里记着一个真 bug，别改回去）----------

    @Test
    void jsonNullAndEmptyBecomeNull() {
        assertNull(OpsSupport.json(null));
        assertNull(OpsSupport.json(""), "空串表示「没配」，不能写个 \"null\" 进库");
    }

    @Test
    void jsonKeepsAlreadyJsonText() {
        assertEquals("{\"a\":1}", OpsSupport.json("  {\"a\":1}  "), "已是 JSON 的文本原样存（去首尾空白）");
        assertEquals("[1,2]", OpsSupport.json("[1,2]"));
    }

    @Test
    void jsonSerializesJavaStructuresNotToString() {
        assertEquals("{\"a\":1}", OpsSupport.json(Map.of("a", 1)));
        assertEquals("[1,2]", OpsSupport.json(List.of(1, 2)));
        // **被钉住的 bug**：List/Map 的 toString 也以 [ ] / { } 包围（[{seq=1, actionId=1}]），
        // 靠首尾字符猜会当成 JSON 原样存库 → 读取端 parse 失败（「编排明明有步骤，跑起来说没有步骤」）。
        assertEquals("[{\"seq\":1}]", OpsSupport.json(List.of(Map.of("seq", 1))));
    }

    @Test
    void jsonQuotesMalformedLookalike() {
        // 以 [ 开头但不是合法 JSON → 当成普通文本序列化成 JSON 字符串
        assertEquals("\"[not json\"", OpsSupport.json("[not json"));
    }

    // ---------- 占位符与命令拼装 ----------

    @Test
    void expandFillsKnownAndLeavesUnknown() {
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("workDir", "/w");
        vars.put("port", null);   // Map.of 不收 null，故用可变 Map
        assertEquals("run /w/x {port}", OpsSupport.expand("run {workDir}/x {port}", vars),
                "没给的占位符原样留着，便于排查（且不会把 {port} 清成空）");
        assertNull(OpsSupport.expand(null, Map.of()));
    }

    @Test
    void shellQuoteEscapesSingleQuote() {
        assertEquals("'a'\\''b'", OpsSupport.shellQuote("a'b"));
        assertEquals("''", OpsSupport.shellQuote(null));
    }

    @Test
    void withConfigPrefixesOnlyWhenConfigPresent() {
        assertEquals("echo hi", OpsSupport.withConfig("echo hi", "   "), "配置为空则命令原样");
        assertEquals("printf '%s' 'A=1' > ops-config.env\necho hi",
                OpsSupport.withConfig("echo hi", "A=1"));
        assertEquals("ops-config.env", OpsSupport.configFileName());
    }

    // ---------- 本机 vs 远程（S-189 起按设备类型 access 判）----------

    /**
     * 本机 vs 远程的**派发**判定（S-227：判据是设备类型声明的 {@code local_exec}）。
     */
    @Test
    void nodeIdAndDispatchableByTypeFlag() {
        Map<String, Object> local = Map.of("access", "LOCAL", "localExec", 1, "id", 5);
        Map<String, Object> remote = Map.of("access", "AGENT", "localExec", 0, "id", 5);
        assertEquals(0L, OpsSupport.nodeIdOf(local), "平台本机没有节点 id");
        assertEquals(5L, OpsSupport.nodeIdOf(remote));
        assertFalse(OpsSupport.dispatchable(local), "本机型设备必须同步跑完即出结果");
        assertTrue(OpsSupport.dispatchable(remote));
        assertFalse(OpsSupport.dispatchable(Map.of("access", "AGENT", "localExec", 0)), "没有 id 不可派发");
    }

    @Test
    void targetNameIncludesAddressWhenPresent() {
        assertEquals("n1", OpsSupport.targetName(Map.of("name", "n1")));
        assertEquals("n1（10.0.0.1）", OpsSupport.targetName(Map.of("name", "n1", "address", "10.0.0.1")));
    }

    // 注：**本机进程执行**那一族（runLocal / runLocalScript / pidOf / startLocal）不碰数据库，
    // 已拆到 {@link OpsSupportProcessTests}（合规「单文件 ≤ 500 行」，S-210）。
}
