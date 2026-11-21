package com.bb_docs.hermitix.orbit.perf;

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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 压测引擎清单的增删改查（{@link PerfEngineCatalog}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉住三件事：① **增删改**真的能落库（用户要的是「页面里加一个引擎」）；
 * ② **还有安装包在用时不可删**（否则那些包变成没归属的孤儿）；
 * ③ **无内置预置**（S-285）——表空即空清单，没有任何写死的引擎 id，全部用户自建。</p>
 *
 * @author aspinacher
 * @since 2026-11-08
 */
class PerfEngineCatalogTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.engine.registry.list")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("perf-engine-catalog-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("pec.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        // 内核建表 + 本插件建表
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from engine_registry");
        db.execute("delete from engine_pack");
    }

    @Test
    void createsEngine() {
        Object raw = call("POST", null, body(
                "code", "myengine", "name", "我的引擎", "scriptFormat", "k6", "language", "javascript",
                "extension", "js"));
        assertNotNull(raw, "响应不能为 null");
        Map<String, Object> out = data(raw);
        assertEquals("myengine", out.get("code"));
        assertEquals("k6", out.get("scriptFormat"));
        assertEquals(1, customCount(), "引擎 +1（S-285：目录零预置，建的每一条都算）");
    }

    @Test
    void rejectsInvalidCode() {
        // code 是**稳定键**（被安装包与场景引用），形态必须受限
        assertEquals(1001, code(call("POST", null, body("code", "K6 大写", "name", "x", "scriptFormat", "k6"))));
        assertEquals(1001, code(call("POST", null, body("code", "", "name", "x", "scriptFormat", "k6"))));
        assertEquals(1001, code(call("POST", null, body("code", "myengine", "name", "", "scriptFormat", "k6"))),
                "名称不能为空");
        assertEquals(1001, code(call("POST", null, body("code", "myengine", "name", "x", "scriptFormat", ""))),
                "脚本格式不能为空——它决定编辑器按什么形态打开");
        assertEquals(0, customCount());
    }

    @Test
    void rejectsDuplicateCode() {
        assertEquals(0, code(call("POST", null, body("code", "myengine", "name", "我的引擎", "scriptFormat", "k6"))));
        assertEquals(1005, code(call("POST", null, body("code", "myengine", "name", "又一个", "scriptFormat", "k6"))),
                "同 code 已存在 → 1005（不静默覆盖）");
        assertEquals(1, customCount());
    }

    /** S-285：没有「内置 id 占用」这回事——目录空时任何合法 code 都可建（含 k6）。 */
    @Test
    void anyCodeCreatableWhenTableEmpty() {
        assertEquals(0, code(call("POST", null, body("code", "k6", "name", "k6", "scriptFormat", "k6"))),
                "目录空 → 可建（无内置占用）");
    }

    @Test
    void updatesEngineButNotItsCode() {
        Map<String, Object> created = data(call("POST", null, body(
                "code", "myengine", "name", "我的引擎", "scriptFormat", "k6")));
        long id = ((Number) created.get("id")).longValue();

        // 改显示名与能力 → 成功
        assertEquals(0, code(call("POST", String.valueOf(id), body(
                "id", id, "code", "myengine", "name", "我的引擎 2", "scriptFormat", "k6",
                "capabilities", "listeners,hosts"))));
        assertEquals("我的引擎 2", nameOf(id));

        // 改 code → 拒绝（它已被安装包与场景引用，改了会让那些引用静默失效）
        assertEquals(1001, code(call("POST", String.valueOf(id), body(
                "id", id, "code", "myengine-new", "name", "我的引擎 2", "scriptFormat", "k6"))));
        assertEquals("myengine", codeOf(id), "code 没被改");
    }

    @Test
    void unitNameDeclaredByEngineAndEditable() {
        // S-106：引擎声明「测试单元」的自称，登记时声明、页面可改（S-285：无种子默认）
        Map<String, Object> created = data(call("POST", null, body(
                "code", "myengine", "name", "我的引擎", "scriptFormat", "k6", "unitName", "执行单元")));
        assertEquals("执行单元", created.get("unitName"), "登记时声明的单元名要存下来");
        long id = ((Number) created.get("id")).longValue();
        assertEquals(0, code(call("POST", String.valueOf(id), body(
                "id", id, "code", "myengine", "name", "我的引擎", "scriptFormat", "k6",
                "unitName", "执行单元 2"))));
        assertEquals("执行单元 2", engineRow("myengine").get("unitName"), "改后要落库");
    }

    private static Map<String, Object> engineRow(String code) {
        List<Map<String, Object>> rows = rows(call("GET", null, null));
        return rows.stream().filter((r) -> code.equals(r.get("code"))).findFirst().orElse(Map.of());
    }

    @Test
    void deletesCustomEngine() {
        Map<String, Object> created = data(call("POST", null, body(
                "code", "myengine", "name", "我的引擎", "scriptFormat", "js")));
        long id = ((Number) created.get("id")).longValue();
        assertEquals(0, code(call("DELETE", String.valueOf(id), null)));
        assertEquals(0, customCount());
    }

    /** 改 / 删**不存在的**引擎 → 1004（不静默当成功——那会让人以为改掉了）。 */
    @Test
    void updatingOrDeletingMissingEngineIsRejected() {
        assertEquals(1004, code(call("POST", "999999", body(
                "id", 999999, "code", "myengine", "name", "我的引擎", "scriptFormat", "js"))),
                "改不存在的 → 1004");
        assertEquals(1004, code(call("DELETE", "999999", null)), "删不存在的 → 1004");
    }

    /** S-285：无「内置不可删」——任何引擎（名下无安装包）用户都可删。 */
    @Test
    void anyEngineIsDeletableWhenNoPacks() {
        data(call("POST", null, body("code", "jmeter", "name", "JMeter", "scriptFormat", "jmx")));
        long id = idOf("jmeter");
        assertEquals(0, code(call("DELETE", String.valueOf(id), null)), "名下无包 → 可删");
        assertEquals(0, count(), "删了就是删了（软删不出现在清单）");
    }

    @Test
    void engineWithPacksCannotBeDeleted() {
        data(call("POST", null, body("code", "jmeter", "name", "JMeter", "scriptFormat", "jmx")));
        long id = idOf("jmeter");
        db.execute("insert into engine_pack (engine_code, version, filename, artifact_id,"
                + " store_key, size_bytes, create_time) values ('jmeter', '5.6.3', 'x.zip', 1, 'k', 0, '2026-01-01 00:00:00')");
        assertEquals(1005, code(call("DELETE", String.valueOf(id), null)),
                "还有安装包挂在下面 → 不许删（否则那些包变成没归属的孤儿）");
        assertEquals(1, count());
    }

    /** S-285：表空就是空清单——没有任何写死的引擎 id、也没有补种。 */
    @Test
    void emptyTableMeansNoEngines() {
        List<Map<String, Object>> rows = rows(call("GET", null, null));
        assertTrue(rows.isEmpty(), "表空 → 清单空（无内置预置、无补种）");
    }

    @Test
    void listIsSortedAndOnlyLiveRows() {
        data(call("POST", null, body("code", "aaa", "name", "A", "scriptFormat", "js")));
        db.execute("insert into engine_registry (code, name, script_format, language, extension,"
                + " builtin, sort_order, is_deleted) values ('zzz', 'Z', 'js', 'javascript', 'js', 0, 99, 0)");
        db.execute("insert into engine_registry (code, name, script_format, language, extension,"
                + " builtin, sort_order, is_deleted) values ('gone', '删了的', 'js', 'javascript', 'js', 0, 1, 1)");
        List<Map<String, Object>> rows = rows(call("GET", null, null));
        assertTrue(rows.stream().noneMatch(r -> "gone".equals(r.get("code"))), "软删的不该出现");
        assertEquals("aaa", rows.get(0).get("code"), "按排序 → code 排");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static int count() {
        return ((Number) db.one("select count(*) as c from engine_registry where is_deleted = 0")
                .get("c")).intValue();
    }

    /**
     * 自定义引擎的条数（**不含内置四引擎**）。
     *
     * <p><b>为什么要另算一个</b>：每次请求前 handler 都会跑一次**幂等种子**
     * （表里没有内置四引擎就按配置键补种）——所以表里<b>一直</b>有四个内置引擎。
     * 断言「新建了一个」要跟种子带来的分开算，否则测的其实不是新建那一条。</p>
     */
    private static int customCount() {
        return ((Number) db.one("select count(*) as c from engine_registry where is_deleted = 0 and builtin = 0")
                .get("c")).intValue();
    }

    private static long idOf(String code) {
        Map<String, Object> row = db.one(
                "select id from engine_registry where code = ? and is_deleted = 0", List.of(code));
        return row == null ? 0 : ((Number) row.get("id")).longValue();
    }

    private static String nameOf(long id) {
        return String.valueOf(db.one("select name from engine_registry where id = ?", List.of(id)).get("name"));
    }

    private static String codeOf(long id) {
        return String.valueOf(db.one("select code from engine_registry where id = ?", List.of(id)).get("code"));
    }

    private static Map<String, Object> body(Object... pairs) {
        Map<String, Object> body = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            body.put(String.valueOf(pairs[i]), pairs[i + 1]);
        }
        return body;
    }

    private static Object call(String method, String id, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.path = "/api/v1/perf-engines/catalog";
        request.pathVars = new LinkedHashMap<>();
        if (id != null) {
            request.pathVars.put("id", id);
        }
        request.body = body == null ? new LinkedHashMap<>() : new LinkedHashMap<>(body);
        ctx.request = request;
        return new PerfEngineCatalog().handle(ctx);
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
        Object data = env(raw).get("data");
        assertNotNull(data, "成功时必须有 data");
        return (Map<String, Object>) data;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object raw) {
        Object data = env(raw).get("data");
        return (List<Map<String, Object>>) data;
    }
}
