package com.bb_docs.hermitix.orbit.diagnosis;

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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 规则库（{@link DiagRuleList} / {@link DiagRuleItem}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>规则库是**平台级**（不按项目分）。钉三件事：**首次读取自动种入内置规则**、且幂等（只在一条都没有时
 * 种，之后不再覆盖用户改动）；作用域**只做大写归一、不做白名单**（`zz` 会原样存成 `ZZ`）；
 * 删除是**软删**（`is_deleted=1`，列表与命中都不再看它）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class DiagnosisRuleTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("diagnosis.ruleList.list")) {
            SqlCatalog.loadText("diagnosis", Files.readString(
                    Path.of("app/plugins/diagnosis/sql/diagnosis.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("diagnosis-rule-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("diag.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/diagnosis/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from diag_rule");
    }

    @Test
    void firstListSeedsBuiltInsIdempotently() {
        assertEquals(0, count(), "初始为空");
        List<Map<String, Object>> seeded = listRules();
        assertTrue(seeded.size() > 0, "首次读取种入内置规则");
        assertEquals(count(), seeded.size(), "库里的就是这些");

        int previousOrder = -1;
        for (Map<String, Object> rule : seeded) {
            int order = ((Number) rule.get("orderIndex")).intValue();
            assertTrue(order >= previousOrder, "按 order_index 升序");
            previousOrder = order;
        }

        assertEquals(seeded.size(), listRules().size(), "再次读取不重复种入");
    }

    @Test
    void createRuleDefaultsOrderAndNormalizesScope() {
        assertEquals(1001, code(createRule(Map.of("keywords", "abc"))), "缺名称");
        assertEquals(1001, code(createRule(Map.of("name", "自定义"))), "缺关键词");

        long first = ruleId(createRule(Map.of("name", "规则一", "keywords", "a,b")));
        long second = ruleId(createRule(Map.of("name", "规则二", "keywords", "c", "scope", "zz")));
        assertEquals(0, intField("order_index", first), "空表起编：第一条 order 0");
        assertEquals(1, intField("order_index", second), "依次 +1");
        assertEquals("ALL", field(first, "scope"), "缺省作用域 ALL");
        assertEquals("ZZ", field(second, "scope"), "只大写归一，不做白名单");
        assertEquals(1, intField("enabled", first), "缺省启用");

        long disabled = ruleId(createRule(Map.of("name", "停用", "keywords", "d", "enabled", false)));
        assertEquals(0, intField("enabled", disabled), "显式停用");
    }

    @Test
    void ruleItemUpdateAndSoftDelete() {
        long id = ruleId(createRule(Map.of("name", "规则一", "keywords", "a")));

        assertEquals(1004, code(new DiagRuleItem().handle(ctx("PUT", 999999L, Map.of("name", "x", "keywords", "y")))));
        assertEquals(1004, code(new DiagRuleItem().handle(ctx("DELETE", 999999L, null))));
        assertEquals(1001, code(new DiagRuleItem().handle(ctx("PUT", id, Map.of("name", " ", "keywords", "y")))));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "改后");
        body.put("keywords", "x,y");
        body.put("scope", "db");
        body.put("advice", "新建议");
        body.put("enabled", false);
        assertEquals(id, ((Number) data(new DiagRuleItem().handle(ctx("PUT", id, body))).get("id")).longValue());
        assertEquals("改后", field(id, "name"));
        assertEquals("DB", field(id, "scope"), "大写归一");
        assertEquals(0, intField("enabled", id));

        assertEquals(1, data(new DiagRuleItem().handle(ctx("DELETE", id, null))).get("deleted"));
        assertEquals(1, intField("is_deleted", id), "软删");
        assertTrue(listRules().stream().noneMatch(r -> ((Number) r.get("id")).longValue() == id), "列表不再出");
        assertEquals(1004, code(new DiagRuleItem().handle(ctx("DELETE", id, null))), "删后再删 → 1004");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Object createRule(Map<String, Object> body) {
        return new DiagRuleList().handle(ctx("POST", null, body));
    }

    private static long ruleId(Object raw) {
        return ((Number) data(raw).get("id")).longValue();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> listRules() {
        return (List<Map<String, Object>>) ((Map<String, Object>)
                new DiagRuleList().handle(ctx("GET", null, null))).get("data");
    }

    private static Object field(long id, String column) {
        return db.one("select " + column + " from diag_rule where id = ?", List.of(id)).get(column);
    }

    private static int intField(String column, long id) {
        return ((Number) field(id, column)).intValue();
    }

    private static int count() {
        return ((Number) db.one("select count(*) as n from diag_rule").get("n")).intValue();
    }

    private static ScriptContext ctx(String method, Long id, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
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
