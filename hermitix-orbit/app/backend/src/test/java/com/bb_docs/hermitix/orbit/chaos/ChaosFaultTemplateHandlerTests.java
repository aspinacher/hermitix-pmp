package com.bb_docs.hermitix.orbit.chaos;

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
 * 混沌**故障模板库**（{@link ChaosFaultTemplateHandler}）的处理器层用例：真 SQLite + 真 SQL 目录。
 * 覆盖「清单（只列未删、按 id 序）/ 详情（在 / 不在）/ 新建（必填校验、同类型禁重复、enabled 缺省与显式）/
 * 整体替换（不存在 1004、必填校验、同类型让位给自己、被他人占用 1001、成功改写）/ 删除（不存在 1004、
 * 软删改名以释放唯一键并保留原名）/ 方法分派（id 有无 × GET/DELETE/其它、method 为 null）」。
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class ChaosFaultTemplateHandlerTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("chaos.faultTemplate.list")) {
            SqlCatalog.loadText("chaos", Files.readString(
                    Path.of("app/modules/chaos/sql/chaos.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("chaos-template-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("template.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/chaos/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void cleanTables() {
        db.execute("delete from chaos_fault_template");
    }

    // ── 清单 / 详情 ────────────────────────────────────────────────────

    @Test
    void listReturnsActiveTemplatesOrderedById() {
        long first = create("CPU 占用", "CPU 打满");
        long second = create("网络延迟", "加 300ms 延迟");

        List<Map<String, Object>> rows = listData(handle("GET", null, null));
        assertEquals(2, rows.size());
        assertEquals(first, ((Number) rows.get(0).get("id")).longValue(), "按 id 升序");
        assertEquals(second, ((Number) rows.get(1).get("id")).longValue());
        // 列已别名为驼峰
        assertTrue(rows.get(0).containsKey("faultType"));
        assertTrue(rows.get(0).containsKey("defaultSteadyState"));
        assertTrue(rows.get(0).containsKey("createTime"));
    }

    @Test
    void detailFoundAndMissing() {
        long id = create("磁盘 IO 高", "IO 打满");
        Map<String, Object> row = data(handle("GET", id, null));
        assertEquals(id, ((Number) row.get("id")).longValue());
        assertEquals("磁盘 IO 高", row.get("faultType"));

        assertEquals(1004, code(handle("GET", 999999L, null)), "不存在 → 1004");
    }

    // ── 新建 ────────────────────────────────────────────────────────────

    @Test
    void createValidatesRequiredFieldsAndUniqueness() {
        assertEquals(1001, code(handle("POST", null, body(null, "名称"))), "缺故障类型");
        assertEquals(1001, code(handle("POST", null, body("CPU 占用", null))), "缺故障名称");
        assertEquals(1001, code(handle("POST", null, body("   ", "名称"))), "空白类型也算缺");

        create("CPU 占用", "CPU 打满");
        assertEquals(1001, code(handle("POST", null, body("CPU 占用", "另一个名字"))),
                "同故障类型只允许一个模板");
    }

    @Test
    void createDefaultsEnabledAndRecordsCreator() {
        handle("POST", null, body("CPU 占用", "CPU 打满"));
        Map<String, Object> row = db.one(
                "select enabled, creator, param_schema from chaos_fault_template where fault_type = 'CPU 占用'",
                List.of());
        assertEquals(1, ((Number) row.get("enabled")).intValue(), "缺省启用");
        assertEquals("alice", row.get("creator"));
        assertNull(row.get("param_schema"), "未给的参数 schema 落 null");

        Map<String, Object> off = body("网络延迟", "延迟");
        off.put("enabled", false);
        off.put("paramSchema", "   ");   // 空白视为未给
        handle("POST", null, off);
        Map<String, Object> offRow = db.one(
                "select enabled, param_schema from chaos_fault_template where fault_type = '网络延迟'", List.of());
        assertEquals(0, ((Number) offRow.get("enabled")).intValue(), "显式 false → 0");
        assertNull(offRow.get("param_schema"), "空白 schema 落 null");
    }

    // ── 整体替换 ────────────────────────────────────────────────────────

    @Test
    void updateGuardsExistenceAndUniqueness() {
        assertEquals(1004, code(handle("PUT", 999999L, body("x", "y"))), "不存在 → 1004");

        long id = create("CPU 占用", "CPU 打满");
        assertEquals(1001, code(handle("PUT", id, body(null, "名字"))), "缺类型");
        assertEquals(1001, code(handle("PUT", id, body("CPU 占用", null))), "缺名称");

        // 换成别的模板已占用的故障类型 → 拒
        create("网络延迟", "延迟");
        assertEquals(1001, code(handle("PUT", id, body("网络延迟", "改"))), "类型被他人占用");

        // 类型不变（就是自己）→ 允许；并把名称 / 说明改掉
        Map<String, Object> body = body("CPU 占用", "改名后");
        body.put("description", "说明");
        assertEquals(0, code(handle("PUT", id, body)));
        Map<String, Object> row = db.one(
                "select fault_name, description from chaos_fault_template where id = ?", List.of(id));
        assertEquals("改名后", row.get("fault_name"));
        assertEquals("说明", row.get("description"));
    }

    // ── 删除 ────────────────────────────────────────────────────────────

    @Test
    void removeSoftDeletesRenamesTypeAndFreesTheKey() {
        assertEquals(1004, code(handle("DELETE", 999999L, null)), "不存在 → 1004");

        long id = create("CPU 占用", "CPU 打满");
        Map<String, Object> result = data(handle("DELETE", id, null));
        assertEquals(Boolean.TRUE, result.get("deleted"));

        // 已从详情 / 清单里消失
        assertEquals(1004, code(handle("GET", id, null)));
        assertTrue(listData(handle("GET", null, null)).isEmpty());

        // 软删同时把故障类型改名并保留原名，从而释放唯一键
        Map<String, Object> row = db.one(
                "select fault_type, description, is_deleted from chaos_fault_template where id = ?", List.of(id));
        assertEquals("CPU 占用#deleted-" + id, row.get("fault_type"), "删除时改名以释放唯一键");
        assertTrue(String.valueOf(row.get("description")).contains("[原故障类型：CPU 占用]"), "原名留在说明里");
        assertEquals(1, ((Number) row.get("is_deleted")).intValue());

        // 同类型因此可再建
        long rebuilt = create("CPU 占用", "重建");
        assertTrue(rebuilt > 0, "释放唯一键后同类型应能重建");
    }

    // ── 方法分派 ────────────────────────────────────────────────────────

    @Test
    void methodAndIdDispatch() {
        long id = create("CPU 占用", "CPU 打满");

        // method 为 null 视为 GET：无 id → 清单，有 id → 详情
        assertEquals(1, listData(handle(null, null, null)).size());
        assertEquals(id, ((Number) data(handle(null, id, null)).get("id")).longValue());

        // 其它方法（非 GET/DELETE）：无 id → 新建，有 id → 整体替换
        Map<String, Object> created = data(handle("PATCH", null, body("网络延迟", "延迟")));
        long secondId = ((Number) created.get("id")).longValue();
        assertTrue(secondId > 0);
        assertEquals(0, code(handle("PATCH", secondId, body("网络延迟", "延迟二"))));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long create(String faultType, String faultName) {
        return ((Number) data(handle("POST", null, body(faultType, faultName))).get("id")).longValue();
    }

    private static Object handle(String method, Long id, Map<String, Object> body) {
        Map<String, String> pathVars = id == null ? new LinkedHashMap<>() : Map.of("id", String.valueOf(id));
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", 1L);
        context.project = project;
        context.workType = "chaos";
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        context.user = user;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.pathVars = pathVars;
        request.body = body == null ? new LinkedHashMap<>() : body;
        context.request = request;
        return new ChaosFaultTemplateHandler().handle(context);
    }

    private static Map<String, Object> body(String faultType, String faultName) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("faultType", faultType);
        body.put("faultName", faultName);
        return body;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> envelope(Object raw) {
        return (Map<String, Object>) raw;
    }

    private static int code(Object raw) {
        Object code = envelope(raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) envelope(raw).get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listData(Object raw) {
        return (List<Map<String, Object>>) envelope(raw).get("data");
    }
}
