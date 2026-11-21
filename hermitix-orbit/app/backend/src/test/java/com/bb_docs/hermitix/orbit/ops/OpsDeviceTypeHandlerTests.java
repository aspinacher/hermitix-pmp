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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 设备类型（{@link OpsDeviceTypeHandler}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉三类行为：**按名幂等补种**五种内置（重复打开列表不重复种、用户改过的不被覆盖）、
 * **内置不可改 / 不可删**、以及**有设备挂着的自定义类型禁删**（否则设备 {@code device_type} 悬空）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class OpsDeviceTypeHandlerTests {

    private static final String BASE = "/api/v1/ops/device-types";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("deviceType.list")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/modules/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("ops-device-type-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("devicetype.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
    void clean() {
        db.execute("delete from ops_node");
        db.execute("delete from ops_device_type");
    }

    // ── 幂等补种 ────────────────────────────────────────────────────────

    @Test
    void listSeedsFiveBuiltinsOnlyOnce() {
        List<Map<String, Object>> first = list(listAll());
        assertEquals(5, first.size(), "首次打开列表种五种内置");
        assertTrue(first.stream().allMatch(row -> ((Number) row.get("builtin")).intValue() == 1),
                "五种都是内置（builtin=1）");
        assertEquals("平台本机", first.get(0).get("name"), "内置里必须有一个本地型（LOCAL）");
        assertTrue(first.stream().anyMatch(row -> "LOCAL".equals(row.get("access"))),
                "本地型 access=LOCAL——废除 kind 后本机同步执行的唯一入口");
        assertNotNull(first.get(0).get("paramSchema"), "列表也带参数模板");

        // 再打开一次：已存在的按名跳过，不重复种
        assertEquals(5, list(listAll()).size(), "重复打开不重复种");
    }

    @Test
    void seedKeepsExistingRowUntouched() {
        // 先种一轮，再手工把「执行机」改成另一副样子（模拟用户改过 / 老库已有），
        // 补种必须按名跳过、不覆盖——否则用户的改动开着开着就没了
        listAll();
        db.execute("update ops_device_type set description = '我改过的说明' where name = '执行机'");

        listAll();
        assertEquals(5, list(listAll()).size());
        assertEquals("我改过的说明",
                db.one("select description as d from ops_device_type where name = '执行机'").get("d"),
                "已存在的内置不被补种覆盖");
    }

    // ── 单体读 ──────────────────────────────────────────────────────────

    @Test
    void detailReturnsRowAndRejectsMissing() {
        long id = anyBuiltinId("服务器");

        Map<String, Object> row = data(callType("GET", id));
        assertEquals("服务器", row.get("name"));
        assertEquals("PERF", row.get("domain"));
        assertEquals("SSH", row.get("access"), "服务器=SSH 接入");

        assertEquals(1004, code(callType("GET", 999999L)));
    }

    // ── 自建 ────────────────────────────────────────────────────────────

    @Test
    void createStoresUserTypeAndGuardsInput() {
        assertEquals(1001, code(save("POST", null, Map.of("name", "   "))), "空名");
        create(Map.of("name", "服务器"));
        assertEquals(1005, code(save("POST", null, Map.of("name", "服务器"))), "同名已存在");

        long id = create(Map.of("name", "边缘节点", "domain", "MIDDLEWARE", "access", "SSH",
                "paramSchema", "{\"端口\":\"22\"}", "description", "机房外的机器"));
        Map<String, Object> row = data(callType("GET", id));
        assertEquals("边缘节点", row.get("name"));
        assertEquals("MIDDLEWARE", row.get("domain"));
        assertEquals("SSH", row.get("access"));
        assertEquals(0, ((Number) row.get("builtin")).intValue(), "自建的是 builtin=0");
    }

    @Test
    void updateAppliesToUserTypeAndGuardsBuiltinAndMissing() {
        long id = create(Map.of("name", "旧名", "access", "SSH"));

        assertEquals(1001, code(save("PUT", id, Map.of("name", ""))), "改名成空 → 1001");
        assertEquals(1004, code(save("PUT", 999999L, Map.of("name", "x"))), "改不存在的 → 1004");

        long builtin = anyBuiltinId("服务器");
        assertEquals(1005, code(save("PUT", builtin, Map.of("name", "改名"))), "内置不可改");

        assertTrue(data(save("PUT", id, Map.of("name", "新名", "domain", "PERF", "access", "AGENT")))
                .containsKey("id"));
        Map<String, Object> row = data(callType("GET", id));
        assertEquals("新名", row.get("name"));
        assertEquals("AGENT", row.get("access"), "改名与接入方式一起生效");
    }

    // ── 删除 ────────────────────────────────────────────────────────────

    @Test
    void deleteRejectsTypeStillUsedByNodes() {
        long id = create(Map.of("name", "自建服务器", "access", "SSH"));
        addNode("n1", "自建服务器");

        assertEquals(1005, code(callType("DELETE", id)),
                "还有设备挂在该类型下 → 1005（否则 device_type 悬空）");
        assertNotNull(db.one("select id from ops_device_type where id = ?", List.of(id)), "被挡下没删");

        // 把设备改挂到别的类型，再删就放行
        db.execute("update ops_node set device_type = '服务器' where name = 'n1'");
        assertEquals(Boolean.TRUE, data(callType("DELETE", id)).get("deleted"));
        assertEquals(0, ((Number) db.one("select count(1) as c from ops_device_type where id = ?",
                List.of(id)).get("c")).intValue(), "无设备挂着可删");
    }

    /**
     * 内置类型**不可删**——类注释写明「可改但不可删」，且删掉「平台本机」会让本机同步执行这条路径彻底消失。
     * 删除 SQL 里 `and builtin = 0` 是硬保护，但处理器必须**先把拒绝说出来**（1005），
     * 不能执行一条 0 行的删除却回 `{deleted:true}`——那等于哄用户「删掉了」，刷新一下又回来了（S-204）。
     */
    @Test
    void deleteBuiltinTypeRejected() {
        long id = anyBuiltinId("平台本机");

        assertEquals(1005, code(callType("DELETE", id)), "内置不可删要明确报错（不是静默成功）");
        assertNotNull(db.one("select id from ops_device_type where id = ?", List.of(id)), "内置行仍在");
    }

    @Test
    void deleteRejectsMissing() {
        assertEquals(1004, code(callType("DELETE", 999999L)));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    /** 走 POST / PUT 写一个类型（id 为 null 即新建），回信封。 */
    private static Object save(String method, Long id, Map<String, Object> body) {
        String path = id == null ? BASE : BASE + "/" + id;
        return call(method, path, id == null ? null : "id", id, body);
    }

    /** 新建一个类型，回 id；写失败即测试失败。 */
    private static long create(Map<String, Object> body) {
        Object raw = save("POST", null, body);
        Map<String, Object> out = data(raw);
        if (out == null || !out.containsKey("id")) {
            throw new AssertionError("创建应成功，实际信封：" + raw);
        }
        return ((Number) out.get("id")).longValue();
    }

    /** 走 `/{id}` 形态的路由（GET 详情 / DELETE）。 */
    private static Object callType(String method, long id) {
        return call(method, BASE + "/" + id, "id", id, null);
    }

    /** 取整个列表（顺带触发补种）。 */
    private static Object listAll() {
        return call("GET", BASE, null, null, null);
    }

    private static void addNode(String name, String deviceType) {
        db.insert("insert into ops_node (name, device_type, status) values (?, ?, 'ONLINE')",
                List.of(name, deviceType));
    }

    /** 先种一轮内置，取出某个内置的 id。 */
    private static long anyBuiltinId(String name) {
        listAll();
        return ((Number) db.one("select id from ops_device_type where name = ?", List.of(name)).get("id"))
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
        return new OpsDeviceTypeHandler().handle(context);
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
