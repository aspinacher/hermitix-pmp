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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 资源池（S-98 阶段① + S-98a 可见域）：池 CRUD + 成员（`nodeIds`）整体替换语义 + 形态校验，
 * 以及**可见域**（`domains` 多值、空＝通用、`?domain=` 取交集过滤）。
 *
 * <p>用**真 SQLite + 真处理器 + 真 SQL 目录**跑（与其它插件单测同法）。</p>
 *
 * @author aspinacher
 * @since 2026-10-26
 */
class OpsPoolTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("pool.list")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/modules/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("ops-pool-test");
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
        db.execute("delete from ops_pool_node");
        db.execute("delete from ops_pool");
    }

    private ScriptContext context(String method, Map<String, String> pathVars, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.pathVars = pathVars == null ? new LinkedHashMap<>() : pathVars;
        request.body = body == null ? new LinkedHashMap<>() : body;
        ctx.request = request;
        return ctx;
    }

    private ScriptContext context(String method, Map<String, String> pathVars, Map<String, Object> body,
                                  Map<String, String> params) {
        ScriptContext ctx = context(method, pathVars, body);
        if (params != null) {
            ctx.request.params.putAll(params);
        }
        return ctx;
    }

    private static Map<String, String> idPath(long id) {
        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("id", String.valueOf(id));
        return pathVars;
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
        return (Integer) ((Map<?, ?>) envelope).get("code");
    }

    private long create(Map<String, Object> body) {
        return ((Number) data(new OpsPoolHandler().handle(
                context("POST", null, body))).get("id")).longValue();
    }

    @Test
    void poolCrudWithMembers() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "压测执行机池");
        body.put("domains", List.of("PERF"));
        body.put("form", "CONTAINER");
        body.put("nodeIds", List.of(11, 12));
        long id = create(body);
        assertTrue(id > 0);

        List<Map<String, Object>> list = rows(new OpsPoolHandler().handle(context("GET", null, null)));
        assertEquals(1, list.size());
        assertEquals("压测执行机池", list.get(0).get("name"));
        assertEquals("PERF", list.get(0).get("domains"));
        assertEquals("CONTAINER", list.get(0).get("form"));
        assertEquals(List.of(11L, 12L), list.get(0).get("nodeIds"));

        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("id", String.valueOf(id));
        // 更新：nodeIds 整体替换；可见域改多值
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("name", "压测执行机池-改");
        update.put("domains", List.of("MIDDLEWARE", "MOCK"));
        update.put("form", "VM");
        update.put("nodeIds", List.of(2));
        assertEquals(0, code(new OpsPoolHandler().handle(context("PUT", pathVars, update))));
        Map<String, Object> detail = data(new OpsPoolHandler().handle(context("GET", pathVars, null)));
        assertEquals("VM", detail.get("form"));
        assertEquals("MIDDLEWARE,MOCK", detail.get("domains"));
        assertEquals(List.of(2L), detail.get("nodeIds"), "成员应整体替换");

        // 删除：池与成员一并清（硬删）
        assertEquals(0, code(new OpsPoolHandler().handle(context("DELETE", pathVars, null))));
        assertTrue(rows(new OpsPoolHandler().handle(context("GET", null, null))).isEmpty());
        assertEquals(0, ((Number) db.one("select count(1) as c from ops_pool_node").get("c")).intValue());
    }

    @Test
    void poolRejectsBlankNameBadFormAndDuplicate() {
        assertEquals(1001, code(new OpsPoolHandler().handle(
                context("POST", null, Map.of("name", "")))));
        assertEquals(1001, code(new OpsPoolHandler().handle(context("POST", null,
                new LinkedHashMap<>(Map.of("name", "x", "form", "POD"))))));

        assertEquals(0, code(new OpsPoolHandler().handle(
                context("POST", null, new LinkedHashMap<>(Map.of("name", "重复池"))))));
        assertEquals(1005, code(new OpsPoolHandler().handle(
                context("POST", null, new LinkedHashMap<>(Map.of("name", "重复池"))))));

        Map<String, String> missing = new LinkedHashMap<>();
        missing.put("id", "99999");
        assertEquals(1004, code(new OpsPoolHandler().handle(context("GET", missing, null))));
    }

    @Test
    void domainsAreNormalizedUppercasedAndDeduped() {
        // 列表含大小写混写与空白项：归一成「大写、去重、逗号分隔」（P5 起 MOCK+PERF 混域会被拒，这里用不冲突的组合）
        create(new LinkedHashMap<>(Map.of("name", "归一池", "domains", List.of("mock", " MOCK ", "middleware", "  "))));
        Map<String, Object> row = rows(new OpsPoolHandler().handle(context("GET", null, null))).get(0);
        assertEquals("MOCK,MIDDLEWARE", row.get("domains"));
    }
    @Test
    void domainFilterKeepsMatchingOrUniversalOnly() {
        create(new LinkedHashMap<>(Map.of("name", "压测池", "domains", List.of("PERF"))));
        create(new LinkedHashMap<>(Map.of("name", "挡板池", "domains", List.of("MOCK"))));
        create(new LinkedHashMap<>(Map.of("name", "通用池", "domains", List.of())));

        // 不带宽：全量（管理页）
        assertEquals(3, rows(new OpsPoolHandler().handle(context("GET", null, null))).size());
        // ?domain=MOCK：挡板池 + 通用池（空＝通用）
        List<String> mockNames = names(new OpsPoolHandler().handle(context("GET", null, null, Map.of("domain", "MOCK"))));
        assertTrue(mockNames.contains("挡板池") && mockNames.contains("通用池"), "应含挡板池与通用池：" + mockNames);
        assertTrue(!mockNames.contains("压测池"), "不该含压测池：" + mockNames);
        // ?domain=PERF：压测池 + 通用池
        List<String> perfNames = names(new OpsPoolHandler().handle(context("GET", null, null, Map.of("domain", "PERF"))));
        assertTrue(perfNames.contains("压测池") && perfNames.contains("通用池"), "应含压测池与通用池：" + perfNames);
        assertTrue(!perfNames.contains("挡板池"), "不该含挡板池：" + perfNames);
    }

    private static List<String> names(Object envelope) {
        return rows(envelope).stream().map((row) -> String.valueOf(row.get("name"))).toList();
    }

    @Test
    void scopeTiersDefaultAndValidation() {
        // 默认 PLATFORM
        create(new LinkedHashMap<>(Map.of("name", "平台池")));
        Map<String, Object> row = rows(new OpsPoolHandler().handle(context("GET", null, null))).get(0);
        assertEquals("PLATFORM", row.get("scope"));
        assertNull(row.get("projectId"));

        // PROJECT 缺 projectId → 1001
        assertEquals(1001, code(new OpsPoolHandler().handle(context("POST", null,
                new LinkedHashMap<>(Map.of("name", "项目池", "scope", "PROJECT"))))));
        long pid = create(new LinkedHashMap<>(Map.of("name", "项目池", "scope", "PROJECT", "projectId", 7)));
        Map<String, Object> proj = data(new OpsPoolHandler().handle(context("GET", idPath(pid), null)));
        assertEquals("PROJECT", proj.get("scope"));
        assertEquals(7L, ((Number) proj.get("projectId")).longValue());

        // TYPE 缺 workType → 1001；补齐后可建
        assertEquals(1001, code(new OpsPoolHandler().handle(context("POST", null,
                new LinkedHashMap<>(Map.of("name", "类型池", "scope", "TYPE", "projectId", 7))))));
        create(new LinkedHashMap<>(Map.of("name", "类型池", "scope", "TYPE", "projectId", 7, "workType", "performance")));

        // 非法 scope → 1001
        assertEquals(1001, code(new OpsPoolHandler().handle(context("POST", null,
                new LinkedHashMap<>(Map.of("name", "x", "scope", "POD"))))));
    }

    @Test
    void projectQueryUnionsPlatformAndMine() {
        create(new LinkedHashMap<>(Map.of("name", "平台池")));
        create(new LinkedHashMap<>(Map.of("name", "项目7池", "scope", "PROJECT", "projectId", 7)));
        create(new LinkedHashMap<>(Map.of("name", "项目8池", "scope", "PROJECT", "projectId", 8)));
        create(new LinkedHashMap<>(Map.of("name", "项目7性能池", "scope", "TYPE", "projectId", 7, "workType", "performance")));

        // ?projectId=7 → 平台 + 项目7(PROJECT) + 项目7(TYPE)；不含别人的（项目8）
        List<String> p7 = names(new OpsPoolHandler().handle(context("GET", null, null, Map.of("projectId", "7"))));
        assertTrue(p7.contains("平台池") && p7.contains("项目7池") && p7.contains("项目7性能池"), "应含平台+我的：" + p7);
        assertTrue(!p7.contains("项目8池"), "不应含别人的私有池：" + p7);

        // ?projectId=7&workType=functional → 平台 + 项目7(PROJECT)；TYPE 因类型不符被排除
        List<String> p7f = names(new OpsPoolHandler().handle(
                context("GET", null, null, Map.of("projectId", "7", "workType", "functional"))));
        assertTrue(p7f.contains("平台池") && p7f.contains("项目7池"), "应含平台+项目级：" + p7f);
        assertTrue(!p7f.contains("项目7性能池"), "类型不符的 TYPE 池应排除：" + p7f);

        // ?scope=PROJECT → 仅两条 PROJECT
        assertEquals(2, names(new OpsPoolHandler().handle(context("GET", null, null, Map.of("scope", "PROJECT")))).size());
    }
}
