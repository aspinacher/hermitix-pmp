package com.bb_docs.hermitix.orbit.policy;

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

/**
 * 规范档新建 / 编辑（{@link PolicyProfileUpsert}）：真 SQLite（内核 `pm_policy_profile`）+ 真 SQL 目录。
 *
 * <p>L1（钱与门）：入口守卫是这套配置的第一道门——scope 只认 GLOBAL/PROJECT（其余即制动，别把脏 scope
 * 写进库被别的查询按 scope 过滤时漏掉）、名必填、**项目级必须给 project_id**（否则档会挂到一个不存在的项目）、
 * 名去空白后入库。新建与编辑同一条命令，靠 `{id}` 路径变量分流：有 id 走 update、无（或非数字）走 insert。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class PolicyProfileUpsertTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("policy.rule.listEffective")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        // T-17b：policy 键迁插件源（同 JVM 静态目录已装载过则跳过，防重复键）
        if (!SqlCatalog.keys().contains("policy.profile.list")) {
            SqlCatalog.loadText("policy", Files.readString(
                    Path.of("app/backend/src/main/resources/modules/policy/sql/policy.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("policy-upsert-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("policy.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/modules/policy/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from pm_policy_profile");
    }

    // ── 入口守卫 ────────────────────────────────────────────────────────

    @Test
    void rejectsInvalidScope() {
        assertEquals(1001, code(call("POST", null, Map.of("name", "甲"))), "缺 scope");
        assertEquals(1001, code(call("POST", null, Map.of("scope", "X", "name", "甲"))), "scope 非法");
    }

    @Test
    void rejectsBlankName() {
        assertEquals(1001, code(call("POST", null, Map.of("scope", "GLOBAL"))), "缺 name");
        assertEquals(1001, code(call("POST", null, Map.of("scope", "GLOBAL", "name", "   "))), "空白 name");
    }

    @Test
    void projectScopeRequiresProjectId() {
        assertEquals(1001, code(call("POST", null, Map.of("scope", "PROJECT", "name", "甲"))));
    }

    // ── 新建 ────────────────────────────────────────────────────────────

    @Test
    void createsGlobalProfileTrimmingNameAndDefaultingEnabled() {
        Map<String, Object> out = data(call("POST", null, Map.of("scope", "GLOBAL", "name", " 甲 ")));
        long id = ((Number) out.get("id")).longValue();
        assertEquals("GLOBAL", out.get("scope"));
        assertEquals("甲", out.get("name"), "名去空白后入库");

        Map<String, Object> row = row(id);
        assertEquals("GLOBAL", row.get("scope"));
        assertNull(row.get("project_id"), "平台级不带项目");
        assertNull(row.get("work_type"));
        assertEquals(1, ((Number) row.get("enabled")).intValue(), "enabled 缺省 1（启用）");
    }

    @Test
    void createsProjectProfileWithGivenFields() {
        Map<String, Object> out = data(call("POST", null, Map.of(
                "scope", "PROJECT", "project_id", 5, "work_type", "performance", "name", "乙", "enabled", 0)));
        Map<String, Object> row = row(((Number) out.get("id")).longValue());
        assertEquals(5, ((Number) row.get("project_id")).intValue());
        assertEquals("performance", row.get("work_type"));
        assertEquals(0, ((Number) row.get("enabled")).intValue());
    }

    @Test
    void nonNumberEnabledFallsBackToEnabled() {
        Map<String, Object> out = data(call("POST", null, Map.of("scope", "GLOBAL", "name", "丙", "enabled", "x")));
        assertEquals(1, ((Number) row(((Number) out.get("id")).longValue()).get("enabled")).intValue());
    }

    // ── 编辑 ────────────────────────────────────────────────────────────

    @Test
    void updatesExistingRowByPathId() {
        long id = ((Number) data(call("POST", null, Map.of("scope", "GLOBAL", "name", "旧名"))).get("id"))
                .longValue();

        assertEquals(id, ((Number) data(call("PUT", String.valueOf(id), Map.of(
                "scope", "PROJECT", "project_id", 9, "name", "新名", "enabled", 0))).get("id")).longValue());

        Map<String, Object> row = row(id);
        assertEquals("PROJECT", row.get("scope"));
        assertEquals(9, ((Number) row.get("project_id")).intValue());
        assertEquals("新名", row.get("name"));
        assertEquals(0, ((Number) row.get("enabled")).intValue());
        assertEquals(1, ((Number) db.one("select count(1) as c from pm_policy_profile").get("c")).intValue(),
                "编辑不新增行");
    }

    @Test
    void nonNumericPathIdTreatedAsCreate() {
        data(call("PUT", "abc", Map.of("scope", "GLOBAL", "name", "甲")));
        assertEquals(1, ((Number) db.one("select count(1) as c from pm_policy_profile").get("c")).intValue(),
                "非数字 id 当新建");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Map<String, Object> row(long id) {
        return db.one("select scope, project_id, work_type, name, enabled from pm_policy_profile where id = ?",
                List.of(id));
    }

    private static Object call(String method, String id, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.path = "/api/v1/policies";
        request.pathVars = new LinkedHashMap<>();
        if (id != null) {
            request.pathVars.put("id", id);
        }
        request.body = new LinkedHashMap<>(body);
        ctx.request = request;
        return new PolicyProfileUpsert().handle(ctx);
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
}
