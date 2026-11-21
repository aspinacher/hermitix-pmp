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
 * 混沌故障模板库 {@link ChaosFaultTemplateHandler}（`.../chaos-fault-templates`）：
 * 真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>模板库是**平台级**字典——不按项目 / 工作类型隔离（故障类型是「有哪些故障可注入」，与引擎绑定）。
 * 钉三件事：**同一故障类型只允许一个模板**（新建 / 编辑都查重）；整体替换式编辑；
 * 软删**改写 fault_type 释放唯一键**并把原类型名记进 description 备查（删过的类型可再建）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class ChaosFaultTemplateTests {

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
        config.databaseUrl = "jdbc:h2:" + root.resolve("chaos.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
    void clean() {
        db.execute("delete from chaos_fault_template");
    }

    @Test
    void createListDetailAndDuplicateType() {
        assertEquals(1001, code(create(Map.of("faultName", "CPU 满载"))), "缺故障类型");
        assertEquals(1001, code(create(Map.of("faultType", "cpu"))), "缺故障名称");

        long id = createOk("cpu", "CPU 满载", "DB");
        List<Map<String, Object>> rows = list();
        assertEquals(1, rows.size());
        assertEquals("cpu", rows.get(0).get("faultType"));
        assertEquals(1, ((Number) rows.get(0).get("enabled")).intValue(), "缺省启用");

        Map<String, Object> d = data(new ChaosFaultTemplateHandler().handle(ctx("GET", id, null)));
        assertEquals("CPU 满载", d.get("faultName"));
        assertEquals("DB", d.get("defaultSteadyState"));

        assertEquals(1001, code(create(Map.of("faultType", "cpu", "faultName", "重复"))), "同类型只允许一个");
        assertEquals(1004, code(new ChaosFaultTemplateHandler().handle(ctx("GET", 999999L, null))));
    }

    @Test
    void updateReplacesAndKeepsTypeUnique() {
        long a = createOk("cpu", "CPU 满载", null);
        long b = createOk("mem", "内存占用", null);

        assertEquals(1004, code(new ChaosFaultTemplateHandler().handle(ctx("PUT", 999999L,
                Map.of("faultType", "x", "faultName", "y")))));
        assertEquals(1001, code(new ChaosFaultTemplateHandler().handle(ctx("PUT", a,
                Map.of("faultType", "  ", "faultName", "y")))), "空类型");
        assertEquals(1001, code(new ChaosFaultTemplateHandler().handle(ctx("PUT", b,
                Map.of("faultType", "cpu", "faultName", "y")))), "撞他人类型");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("faultType", "mem");
        body.put("faultName", "内存改");
        body.put("description", "说明");
        body.put("enabled", false);
        assertEquals(b, ((Number) data(new ChaosFaultTemplateHandler().handle(ctx("PUT", b, body))).get("id")).longValue());
        assertEquals("内存改", field(b, "fault_name"));
        assertEquals(0, intField(b, "enabled"));
        assertEquals("mem", field(b, "fault_type"), "改成自己的类型放行");
    }

    @Test
    void deleteSoftRenamesTypeAndFreesIt() {
        long id = createOk("cpu", "CPU 满载", null);

        assertEquals(true, data(new ChaosFaultTemplateHandler().handle(ctx("DELETE", id, null))).get("deleted"));
        assertEquals(1, intField(id, "is_deleted"), "软删");
        assertTrue(String.valueOf(field(id, "fault_type")).contains("#deleted-"), "类型改名释放唯一键");
        assertTrue(String.valueOf(field(id, "description")).contains("原故障类型：cpu"), "原名留在说明里");
        assertEquals(1004, code(new ChaosFaultTemplateHandler().handle(ctx("GET", id, null))), "删后取不到");

        long again = createOk("cpu", "CPU 满载重建", null);
        assertTrue(again != id, "删过的类型可以再建");
        assertEquals(1004, code(new ChaosFaultTemplateHandler().handle(ctx("DELETE", id, null))), "删后再删 → 1004");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Object create(Map<String, Object> body) {
        return new ChaosFaultTemplateHandler().handle(ctx("POST", null, body));
    }

    private static long createOk(String faultType, String faultName, String steady) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("faultType", faultType);
        body.put("faultName", faultName);
        if (steady != null) {
            body.put("defaultSteadyState", steady);
        }
        return ((Number) data(create(body)).get("id")).longValue();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list() {
        return (List<Map<String, Object>>) ((Map<String, Object>)
                new ChaosFaultTemplateHandler().handle(ctx("GET", null, null))).get("data");
    }

    private static Object field(long id, String column) {
        return db.one("select " + column + " from chaos_fault_template where id = ?", List.of(id)).get(column);
    }

    private static int intField(long id, String column) {
        return ((Number) field(id, column)).intValue();
    }

    private static ScriptContext ctx(String method, Long id, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        ctx.user = user;
        ServerRequest request = new ServerRequest();
        request.method = method;
        Map<String, String> pathVars = new LinkedHashMap<>();
        if (id != null) {
            pathVars.put("id", String.valueOf(id));
        }
        request.pathVars = pathVars;
        request.params = new LinkedHashMap<>();
        request.body = body == null ? new LinkedHashMap<>() : body;
        ctx.request = request;
        return ctx;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) ((Map<String, Object>) raw).get("data");
    }

    private static int code(Object raw) {
        Object code = ((Map<String, Object>) raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }
}
