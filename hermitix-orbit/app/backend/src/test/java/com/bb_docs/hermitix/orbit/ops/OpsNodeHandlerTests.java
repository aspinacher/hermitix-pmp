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
 * 设备（{@link OpsNodeHandler}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉三件事：**不自动种设备**（列表默认空）、**设备类型必须是已登记的类型**（`device_type` 是引用，
 * 写个不存在的接入方式即悬空；且处理器会先幂等补种内置类型，否则新库首个设备就被拒）、以及走 `/{id}`
 * 的增删改守卫（空名 1001、重名 1005、改不存在 1004——后者与新建同口径，S-205）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class OpsNodeHandlerTests {

    private static final String BASE = "/api/v1/ops/nodes";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("node.list")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/plugins/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("ops-node-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("node.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
        db.execute("delete from ops_node");
        db.execute("delete from ops_device_type");
    }

    // ── 列表 / 详情 ─────────────────────────────────────────────────────

    @Test
    void listIsEmptyByDefaultAndDetailRejectsMissing() {
        assertEquals(0, list(listAll()).size(), "设备全由用户显式登记，不自动种入");
        assertEquals(1004, code(callType("GET", 999999L)));
    }

    @Test
    void detailFindsRowAndListHasAccessFromDeviceType() {
        long id = create(Map.of("name", "机器甲", "address", "10.0.0.1"));

        Map<String, Object> row = data(callType("GET", id));
        assertEquals("机器甲", row.get("name"));
        assertEquals("服务器", row.get("deviceType"), "未给类型则缺省「服务器」");
        assertEquals("SSH", row.get("access"), "联表带出类型的接入方式（判同步/远程用）");
        assertEquals("UNKNOWN", row.get("status"), "新建设备状态 UNKNOWN，待 agent 心跳推进");
    }

    // ── 新建 ────────────────────────────────────────────────────────────

    @Test
    void createRequiresNameAndKnownDeviceType() {
        assertEquals(1001, code(save("POST", null, Map.of("name", "  ", "deviceType", "服务器"))), "空名");
        assertEquals(1001, code(save("POST", null, Map.of("name", "甲", "deviceType", "查无此型"))),
                "未知的设备类型 → 1001（deviceType 是引用，不能悬空）");

        create(Map.of("name", "甲"));
        // 内置「服务器」由首次保存时幂等补种，故缺省类型可用
        assertTrue(((Number) db.one("select count(1) as c from ops_device_type").get("c")).intValue() >= 5,
                "保存前已补种内置类型（否则新库首个设备就被拒）");
        assertEquals(1005, code(save("POST", null, Map.of("name", "甲", "deviceType", "服务器"))), "同名已存在");
    }

    @Test
    void createStoresFields() {
        long id = create(Map.of("name", "机器乙", "deviceType", "执行机",
                "deviceParams", "{\"令牌\":\"t\"}", "address", "10.0.0.2",
                "tags", "压测,内网", "description", "跑 agent"));

        Map<String, Object> row = data(callType("GET", id));
        assertEquals("执行机", row.get("deviceType"));
        assertEquals("AGENT", row.get("access"));
        assertEquals("{\"令牌\":\"t\"}", row.get("deviceParams"));
        assertEquals("压测,内网", row.get("tags"));
        assertEquals("跑 agent", row.get("description"));
    }

    // ── 修改 ────────────────────────────────────────────────────────────

    @Test
    void updateAppliesToExistingRow() {
        long id = create(Map.of("name", "旧名", "address", "1.1.1.1"));

        assertTrue(data(save("PUT", id, Map.of("name", "新名", "deviceType", "服务器", "address", "2.2.2.2")))
                .containsKey("id"));
        Map<String, Object> row = data(callType("GET", id));
        assertEquals("新名", row.get("name"));
        assertEquals("2.2.2.2", row.get("address"));
    }

    /**
     * 改不存在的设备、或改名撞上别的设备名，都必须**报错**——与新建同口径。
     * 修前改分支两眼一抹黑：`PUT` 不存在的 id 回 `{saved:true}`；改名撞名则撞上 `ops_node` 唯一键、
     * 抛库异常（而非友好 1005）（S-205）。
     */
    @Test
    void updateRejectsMissingRowAndDuplicateName() {
        long b = create(Map.of("name", "机器乙"));
        create(Map.of("name", "机器甲"));

        assertEquals(1004, code(save("PUT", 999999L, Map.of("name", "x", "deviceType", "服务器"))),
                "改不存在的设备 → 1004（不是静默 saved）");
        assertEquals(1005, code(save("PUT", b, Map.of("name", "机器甲", "deviceType", "服务器"))),
                "改名撞已有设备名 → 1005（不是库唯一键异常）");
        assertTrue(data(save("PUT", b, Map.of("name", "机器乙", "deviceType", "服务器"))).containsKey("id"),
                "名字不变不与自己冲突");
    }

    // ── 删除 ────────────────────────────────────────────────────────────

    @Test
    void deleteRemovesRowAndMissingReports1004() {
        long id = create(Map.of("name", "待删"));

        assertEquals(Boolean.TRUE, data(callType("DELETE", id)).get("deleted"));
        assertNull(db.one("select id from ops_node where id = ?", List.of(id)), "硬删行");
        assertEquals(1004, code(callType("DELETE", 999999L)),
                "删不存在的设备 → 1004（S-234-P6 起不再凭空回 deleted:true，S-205 同族口径）");
        assertEquals(1001, code(call("DELETE", BASE, null, null, null)), "无 id → 1001");
    }

    @Test
    void unsupportedMethodRejected() {
        assertEquals(405, code(call("PATCH", BASE, null, null, null)));
        assertEquals(1001, code(call("PUT", BASE, null, null, Map.of("name", "x", "deviceType", "服务器"))));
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
        return new OpsNodeHandler().handle(context);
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
