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
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * 策略规则新建 / 编辑（{@link PolicyRuleUpsert}）的处理器层用例：真 SQLite + 真内核 SQL 目录，直调 handler。
 *
 * <p>逐分支钉住——五个必填 / 枚举校验（规则码、`type` 白名单、`target`、`predicate`、`strictness`）
 * 各回 1001；无 `ruleId`（或非数字）走**新建**、有 `ruleId` 走**整体替换**；`type` / `strictness`
 * 大小写不敏感并归一为大写；`enabled` 缺省为 1、显式 false → 0。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class PolicyRuleUpsertTests {

    private static final long PROFILE = 10L;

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
        Path root = TestTemp.dir("policy-rule-test");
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
        db.execute("delete from pm_policy_rule");
    }

    @Test
    void requiredFieldsAndEnumsValidated() {
        assertEquals(1001, code(run(null, null, null, valid())), "缺规则码");
        assertEquals(1001, code(run(null, "c", null, valid())), "缺 type");
        assertEquals(1001, code(run(null, "c", "X", valid())), "未知 type");
        Map<String, Object> blankTarget = valid();
        blankTarget.put("target", "   ");
        assertEquals(1001, code(run(null, "c", "GATE", blankTarget)), "空白 target");
        Map<String, Object> blankPredicate = valid();
        blankPredicate.put("predicate", "");
        assertEquals(1001, code(run(null, "c", "GATE", blankPredicate)), "空白 predicate");
        Map<String, Object> badStrict = valid();
        badStrict.put("strictness", "x");
        assertEquals(1001, code(run(null, "c", "GATE", badStrict)), "未知 strictness");
    }

    @Test
    void insertCreatesRuleValidatingTypeCaseInsensitively() {
        Map<String, Object> body = valid();
        body.put("strictness", "warn");
        long id = ((Number) data(run(null, "c", "gate", body)).get("id")).longValue();

        Map<String, Object> row = db.one("select profile_id, code, type, target, predicate, strictness, enabled"
                + " from pm_policy_rule where id = ?", List.of(id));
        assertEquals(PROFILE, ((Number) row.get("profile_id")).longValue());
        assertEquals("c", row.get("code"));
        assertEquals("gate", row.get("type"), "type 校验时大小写不敏感，但**原样存**（不归一）");
        assertEquals("t", row.get("target"));
        assertEquals("p", row.get("predicate"));
        assertEquals("WARN", row.get("strictness"), "strictness 归一为大写");
        assertEquals(1, ((Number) row.get("enabled")).intValue(), "enabled 缺省为 1");
    }

    @Test
    void explicitDisableAndTrimmedCode() {
        Map<String, Object> body = valid();
        body.put("strictness", "BLOCK");
        body.put("enabled", 0);   // enabled 只认数字（intOf 非 Number 一律当 1）
        long id = ((Number) data(run(null, "  trimmed.code  ", "REVIEW", body)).get("id")).longValue();

        Map<String, Object> row = db.one("select code, enabled from pm_policy_rule where id = ?", List.of(id));
        assertEquals("trimmed.code", row.get("code"), "code 去掉首尾空白");
        assertEquals(0, ((Number) row.get("enabled")).intValue(), "显式 0 → 停用");
    }

    @Test
    void updateReplacesExistingRule() {
        db.execute("insert into pm_policy_rule (id, profile_id, code, type, target, predicate, strictness)"
                + " values (77, 10, 'old', 'GATE', 't', 'p', 'WARN')");

        Map<String, Object> body = valid();
        body.put("target", "t2");
        body.put("predicate", "p2");
        body.put("strictness", "BLOCK");
        assertEquals(77, ((Number) data(run("77", "c2", "MANDATORY", body)).get("id")).longValue());

        Map<String, Object> row = db.one("select code, type, target, strictness from pm_policy_rule where id = 77",
                List.of());
        assertEquals("c2", row.get("code"));
        assertEquals("MANDATORY", row.get("type"));
        assertEquals("t2", row.get("target"));
        assertEquals("BLOCK", row.get("strictness"));
        assertEquals(1, count("select count(*) as c from pm_policy_rule"), "整体替换、不新增");
    }

    @Test
    void nonNumericRuleIdFallsBackToInsert() {
        // pathVar ruleId 非数字 → pathIdOrMinusOne 视作没有 ruleId → 新建
        long id = ((Number) data(run("not-a-number", "c", "GATE", valid())).get("id")).longValue();
        assertNotEquals(-1L, id, "应走新建路径");
        assertEquals(1, count("select count(*) as c from pm_policy_rule"));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Map<String, Object> valid() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("target", "t");
        body.put("predicate", "p");
        body.put("strictness", "WARN");
        return body;
    }

    /** ruleIdRaw 为 null → 无 ruleId 段（新建）；否则原样放进 path 变量（可非数字）。 */
    private static Object run(String ruleIdRaw, String code, String type, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = ruleIdRaw == null ? "POST" : "PUT";
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("profileId", String.valueOf(PROFILE));
        if (ruleIdRaw != null) {
            vars.put("ruleId", ruleIdRaw);
        }
        request.pathVars = vars;
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("code", code);
        payload.put("type", type);
        payload.putAll(body);
        request.body = payload;
        ctx.request = request;
        return new PolicyRuleUpsert().handle(ctx);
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

    private static int count(String sql) {
        return ((Number) db.one(sql, List.of()).get("c")).intValue();
    }
}
