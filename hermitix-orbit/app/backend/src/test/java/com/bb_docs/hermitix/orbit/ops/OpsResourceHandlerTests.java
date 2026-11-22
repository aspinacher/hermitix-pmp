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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 统一资源 API（{@link OpsResourceHandler}，S-309 R1）处理器层测试——真 SQLite/H2 + 真 SQL 目录
 * （ops V1 → executor V1 → ops V2 资源模型，与 {@code OpsSupportTests} 同一夹具口径），直调 handler。
 *
 * <p>钉住「一切皆资源」读写面的各分支：kind 注册表反查（无 plural 回注册表清单 /
 * 未注册 1004）/ LIST（按名排序、ActionTemplate 种入副作用幂等、labelSelector 全匹配与
 * 空值 / 坏值形态）/ 单体读（在 / 不在 1004）/ POST（name 必填 1001、重复 1001、
 * status 缺省 Pending、labels/spec/status 序列化与兜底）/ PATCH/PUT（PATCH 语义：给了才覆盖、
 * generation 自增、1001 / 1004）/ DELETE（1001 / 1004、物理删）/ 方法分派边界
 * （method 缺省当 GET、不支持的方法 1005）。</p>
 *
 * <p>**顺带钉住 S-316**：{@code labelSelector} 遇上 labels 为 NULL 的行（POST 不给 labels、
 * Pipeline 类本来就不带 labels）按「没有该键、不匹配」处理——修复前 parse("null") 返回 null
 * 直接 NPE（500）。修前必红登记见 04_覆盖率补测日志 第二十二批。</p>
 *
 * <p>不追（与既有登记同口径）：{@code jsonOrExisting}/{@code parse} 的 {@code byte[]} 分支是
 * S-309 R2 把 json 列改 text 之前的遗留——H2/MySQL 方言下 text 列读回是 String，
 * 现有夹具造不出 byte[] 回读，属防御尾巴。</p>
 *
 * @author aspinacher
 * @since 2026-11-23
 */
class OpsResourceHandlerTests {

    private static final String BASE = "/api/v1/ops/resources";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("ops.resource.kindList")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/modules/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("ops-resource-handler-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("resource.db").toString().replace('\\', '/')
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        // S-309 R5-3：资源模型表随 V2 落库——V2 的 Machine 迁移段引用 executor_node，先落 executor 的 V1
        database.runScript(Files.readString(
                Path.of("app/modules/executor/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/ops/db/migration/V2__resource_model.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        // kind 注册表（ops_resource_kind）是静态清单不动；资源行清干净（内置动作随 GET 幂等补种）
        db.execute("delete from ops_resource");
    }

    // ── 夹具：直调 handler ──────────────────────────────────────────────

    private static Object call(String method, String path, Map<String, String> pathVars,
                               Map<String, String> params, Map<String, Object> body) {
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        user.put("roles", List.of("ADMIN"));
        context.user = user;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.path = path;
        request.pathVars = pathVars == null ? new LinkedHashMap<>() : new LinkedHashMap<>(pathVars);
        request.params = params == null ? new LinkedHashMap<>() : new LinkedHashMap<>(params);
        request.body = body == null ? new LinkedHashMap<>() : new LinkedHashMap<>(body);
        context.request = request;
        return new OpsResourceHandler().handle(context);
    }

    /** 走 POST /{plural} 建一个资源（body 缺省只带 name），回信封。 */
    private static Object create(String plural, Map<String, Object> body) {
        Map<String, Object> actual = body == null ? new LinkedHashMap<>() : body;
        return call("POST", BASE + "/" + plural, Map.of("plural", plural), null, actual);
    }

    /** 建一个资源并回 id（写失败即测试失败）。 */
    private static long createOk(String plural, Map<String, Object> body) {
        Object raw = create(plural, body);
        Map<String, Object> out = data(raw);
        if (out == null || !out.containsKey("id")) {
            throw new AssertionError("创建应成功，实际信封：" + raw);
        }
        return ((Number) out.get("id")).longValue();
    }

    private static Object list(String plural, Map<String, String> params) {
        return call("GET", BASE + "/" + plural, Map.of("plural", plural), params, null);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> env(Object raw) {
        return (Map<String, Object>) raw;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) env(raw).get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object raw) {
        return (List<Map<String, Object>>) env(raw).get("data");
    }

    private static int code(Object raw) {
        Object value = env(raw).get("code");
        return value == null ? 0 : ((Number) value).intValue();
    }

    // ── kind 注册表 ─────────────────────────────────────────────────────

    /** 无 plural（或空白）→ 回 kind 注册表清单（S-309 R1：新种类 = 注册表加一行）。 */
    @Test
    void kindRegistryListedWhenPluralMissingOrBlank() {
        Object raw = call("GET", BASE, null, null, null);
        List<Map<String, Object>> kinds = list(raw);
        assertEquals(0, code(raw));
        assertTrue(kinds.size() >= 9, "V2 迁移注册了 9 个 kind，实际：" + kinds.size());
        assertTrue(kinds.stream().anyMatch(row -> "Machine".equals(row.get("kind"))
                && "machines".equals(row.get("plural"))), "注册表应含 Machine/machines");

        // 空白 plural 同口径（路由 {plural} 段为空串的形态）
        Object blank = call("GET", BASE + "/", Map.of("plural", " "), null, null);
        assertEquals(kinds.size(), list(blank).size(), "空白 plural 同样回注册表");
    }

    /** 注册表里没有的 plural → 1004，不是静默空清单。 */
    @Test
    void unknownPluralRejectedWith1004() {
        Object raw = call("GET", BASE + "/nosuchkinds", Map.of("plural", "nosuchkinds"), null, null);
        assertEquals(1004, code(raw));
        assertTrue(env(raw).get("message").toString().contains("资源种类未注册：nosuchkinds"));
    }

    // ── LIST ────────────────────────────────────────────────────────────

    /** LIST 按 kind 过滤、按 name 排序；默认信封字段齐（uid / generation / creator / 默认态）。 */
    @Test
    void listByKindOrderedByNameWithEnvelopeFields() {
        createOk("machines", Map.of("name", "zeta-1", "labels", Map.of("env", "test")));
        createOk("machines", Map.of("name", "alpha-1", "labels", Map.of("env", "test")));

        List<Map<String, Object>> rows = list(list("machines", null));
        assertEquals(2, rows.size(), "只回 Machine 这一种");
        assertEquals("alpha-1", rows.get(0).get("name"), "按 name 排序");
        assertEquals("zeta-1", rows.get(1).get("name"));
        for (Map<String, Object> row : rows) {
            assertEquals("Machine", row.get("kind"));
            assertEquals("default", row.get("namespace"), "namespace 缺省 default");
            assertEquals(1, ((Number) row.get("generation")).intValue());
            assertEquals("alice", row.get("creator"));
            assertEquals(32, String.valueOf(row.get("uid")).length(), "uid 是 32 位无连字符 uuid");
            assertEquals("{\"phase\":\"Pending\"}", row.get("status"), "status 缺省 Pending");
            assertEquals("{\"env\":\"test\"}", row.get("labels"), "labels 对象序列化成 JSON 文本");
        }
    }

    /** ActionTemplate 的 LIST 负责幂等补种内置动作（清场后首个读者补齐，S-309 R5-2）。 */
    @Test
    void actionTemplateListSeedsBuiltinsIdempotently() {
        List<Map<String, Object>> first = list(list("actiontemplates", null));
        assertTrue(first.size() >= 3, "内置动作应被种出来（部署/停止/下发族），实际：" + first.size());
        assertTrue(first.stream().allMatch(row -> "ActionTemplate".equals(row.get("kind"))));

        List<Map<String, Object>> second = list(list("actiontemplates", null));
        assertEquals(first.size(), second.size(), "重复打开不重复种（按名幂等）");
        assertEquals(first.size(),
                db.count("select count(*) from ops_resource where kind = 'ActionTemplate'"));
    }

    // ── labelSelector（S-309：K8s 语义子集，全匹配） ────────────────────

    /**
     * selector 形态：单键 / 多键全匹配 / 无 = 记号忽略 / 不命中回空 /
     * labels 为 NULL 与坏 JSON 的行按「没有该键」处理（S-316 修复点）。
     */
    @Test
    void labelSelectorMatchesAllPairsAndToleratesNullLabels() {
        createOk("machines", Map.of("name", "web-1", "labels", Map.of("env", "test", "tier", "a")));
        createOk("machines", Map.of("name", "web-2", "labels", Map.of("env", "prod")));
        // POST 不带 labels → 库里 NULL；坏 JSON 行直插（解析失败按空表处理）
        createOk("machines", Map.of("name", "web-3"));
        db.execute("insert into ops_resource (kind, name, namespace, labels, status, generation, uid,"
                        + " creator, create_time, modify_time)"
                        + " values ('Machine', 'legacy-1', 'default', 'not-json', '{}', 1, 'u1', 'x',"
                        + " '2026-11-23', '2026-11-23')");

        Map<String, String> single = new LinkedHashMap<>();
        single.put("labelSelector", "env=test");
        List<Map<String, Object>> matched = list(list("machines", single));
        assertEquals(1, matched.size(), "单键只回匹配行（NULL/坏 JSON labels 按「没有该键」不匹配）");
        assertEquals("web-1", matched.get(0).get("name"));

        Map<String, String> multi = new LinkedHashMap<>();
        multi.put("labelSelector", "env=test,tier=a");
        assertEquals("web-1", list(list("machines", multi)).get(0).get("name"), "多键全匹配");

        Map<String, String> multiMiss = new LinkedHashMap<>();
        multiMiss.put("labelSelector", "env=test,tier=b");
        assertTrue(list(list("machines", multiMiss)).isEmpty(), "全匹配有一键不中即整行不匹配");

        Map<String, String> noEq = new LinkedHashMap<>();
        noEq.put("labelSelector", "justatoken");
        assertEquals(4, list(list("machines", noEq)).size(), "没有 = 的记号忽略 → 不筛（回全量）");

        Map<String, String> miss = new LinkedHashMap<>();
        miss.put("labelSelector", "env=staging");
        assertTrue(list(list("machines", miss)).isEmpty(), "不命中回空清单");

        assertEquals(4, list(list("machines", null)).size(), "不带 selector 回全量");
    }

    // ── 单体读 ──────────────────────────────────────────────────────────

    /** GET /{plural}/{name}：在回整行；不在 1004 带名字。 */
    @Test
    void getByNameReturnsRowAndMissingIs1004() {
        createOk("machines", Map.of("name", "web-1", "spec", Map.of("address", "10.0.0.1")));

        Map<String, Object> row = data(call("GET", BASE + "/machines/web-1",
                Map.of("plural", "machines", "name", "web-1"), null, null));
        assertEquals("web-1", row.get("name"));
        assertEquals("{\"address\":\"10.0.0.1\"}", row.get("spec"), "spec 序列化落库读回");

        Object missing = call("GET", BASE + "/machines/ghost",
                Map.of("plural", "machines", "name", "ghost"), null, null);
        assertEquals(1004, code(missing));
        assertTrue(env(missing).get("message").toString().contains("Machine/ghost 不存在"));
    }

    // ── POST 创建 ───────────────────────────────────────────────────────

    /** name 必填（缺失 / 空白 1001）、重复 1001；成功路径落默认 namespace 与 Pending 态。 */
    @Test
    void createValidatesNameAndRejectsDuplicates() {
        assertEquals(1001, code(create("machines", Map.of())), "缺 name 1001");
        assertEquals(1001, code(create("machines", Map.of("name", "   "))), "空白 name 1001");

        createOk("machines", Map.of("name", "web-1"));
        Object again = create("machines", Map.of("name", "web-1"));
        assertEquals(1001, code(again), "同名已存在 1001");
        assertTrue(env(again).get("message").toString().contains("Machine/web-1 已存在"));
        assertEquals(1, db.count("select count(*) from ops_resource where kind = 'Machine'"));
    }

    /**
     * 给什么存什么：status 显式给（不走 Pending 缺省）、labels 空对象存 "{}"、
     * spec 是**序列化不了的对象** → 按没设存 null（不把整个创建搞挂）。
     */
    @Test
    void createStoresGivenFieldsAndToleratesUnserializableSpec() {
        Object unserializable = new Object() {
            public String getX() {
                throw new IllegalStateException("boom");
            }
        };
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "web-9");
        body.put("namespace", "team-a");
        body.put("labels", new LinkedHashMap<>());
        body.put("annotations", Map.of("owner", "alice"));
        body.put("spec", unserializable);
        body.put("status", Map.of("phase", "Running"));

        Map<String, Object> row = data(create("machines", body));
        assertEquals("team-a", row.get("namespace"), "namespace 显式给");
        assertEquals("{}", row.get("labels"), "空对象也是「设了」→ 存 {}");
        assertEquals("{\"owner\":\"alice\"}", row.get("annotations"));
        assertNull(row.get("spec"), "序列化失败按没设存 null");
        assertEquals("{\"phase\":\"Running\"}", row.get("status"), "status 显式给不走 Pending 缺省");
    }

    // ── PATCH / PUT ─────────────────────────────────────────────────────

    /** PATCH 语义：给了才覆盖、没给保留现值；generation 自增；缺 name 1001 / 不在 1004。 */
    @Test
    void patchUpdatesOnlyGivenFieldsAndGuards() {
        createOk("machines", Map.of("name", "web-1",
                "labels", Map.of("v", 1), "spec", Map.of("x", 1), "status", Map.of("phase", "Running")));

        assertEquals(1001, code(call("PATCH", BASE + "/machines/",
                Map.of("plural", "machines"), null, Map.of("labels", Map.of()))), "缺 name 1001");
        assertEquals(1004, code(call("PATCH", BASE + "/machines/ghost",
                Map.of("plural", "machines", "name", "ghost"), null, Map.of("labels", Map.of()))),
                "不在 1004");

        // 只给 labels 与 spec：annotations/status 保留现值
        Map<String, Object> patch = new LinkedHashMap<>();
        patch.put("labels", Map.of("v", 2));
        patch.put("spec", Map.of("x", 2));
        Map<String, Object> updated = data(call("PATCH", BASE + "/machines/web-1",
                Map.of("plural", "machines", "name", "web-1"), null, patch));
        assertEquals("{\"v\":2}", updated.get("labels"), "给了就覆盖");
        assertEquals("{\"x\":2}", updated.get("spec"));
        assertNull(updated.get("annotations"), "没给保留（原本就没设）");
        assertEquals("{\"phase\":\"Running\"}", updated.get("status"), "status 没给保留");
        assertEquals(2, ((Number) updated.get("generation")).intValue(), "generation 自增");

        // 再 PATCH 一次：annotations 从有到更新，generation 继续 +1；PUT 同分支
        Map<String, Object> patch2 = new LinkedHashMap<>();
        patch2.put("annotations", Map.of("note", "ok"));
        Map<String, Object> again = data(call("PUT", BASE + "/machines/web-1",
                Map.of("plural", "machines", "name", "web-1"), null, patch2));
        assertEquals("{\"note\":\"ok\"}", again.get("annotations"));
        assertEquals(3, ((Number) again.get("generation")).intValue(), "PUT 同口径再自增");
        assertEquals("{\"v\":2}", again.get("labels"), "labels 没给保留");
    }

    // ── DELETE ──────────────────────────────────────────────────────────

    /** DELETE：缺 name 1001 / 不在 1004 / 在则删（S-309 R1 设计为**物理删**），删后读不回。 */
    @Test
    void deleteGuardsAndRemovesRow() {
        long id = createOk("machines", Map.of("name", "web-1", "labels", Map.of("env", "test")));

        assertEquals(1001, code(call("DELETE", BASE + "/machines/",
                Map.of("plural", "machines"), null, null)), "缺 name 1001");
        assertEquals(1004, code(call("DELETE", BASE + "/machines/ghost",
                Map.of("plural", "machines", "name", "ghost"), null, null)), "不在 1004");

        Object removed = call("DELETE", BASE + "/machines/web-1",
                Map.of("plural", "machines", "name", "web-1"), null, null);
        assertEquals(Boolean.TRUE, data(removed).get("deleted"));
        assertEquals(0, db.count("select count(*) from ops_resource where id = ?", Arrays.asList(id)),
                "ops.resource.delete 是物理删（行不在）");
        assertEquals(1004, code(call("GET", BASE + "/machines/web-1",
                Map.of("plural", "machines", "name", "web-1"), null, null)), "删后读不回");
    }

    // ── 方法分派边界 ────────────────────────────────────────────────────

    /** method 缺省当 GET；不在 GET/POST/PATCH/PUT/DELETE 集合里的方法 1005。 */
    @Test
    void nullMethodDefaultsToGetAndUnsupportedMethodIs1005() {
        createOk("machines", Map.of("name", "web-1"));

        Object listed = call(null, BASE + "/machines", Map.of("plural", "machines"), null, null);
        assertEquals(0, code(listed), "method 缺省当 GET");
        assertEquals(1, list(listed).size());

        Object unsupported = call("HEAD", BASE + "/machines/web-1",
                Map.of("plural", "machines", "name", "web-1"), null, null);
        assertEquals(1005, code(unsupported), "不支持的方法 1005");
        assertTrue(env(unsupported).get("message").toString().contains("不支持的方法：HEAD"));
    }
}
