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

/**
 * 规则删除的**归属校验**（S-77）。
 *
 * <p>缺陷：`PolicyRuleDelete` 只取 `ruleId`、不校验它属于路径声明的 `profileId` → **任何档案路径可删任何规则**
 * （越权）。修法：`where id = ? and profile_id = ?` 双参 + 删不到回 1004。</p>
 *
 * <p>用真 SQLite + 真处理器 + 真 kernel SQL 目录跑。</p>
 *
 * @author aspinacher
 * @since 2026-10-27
 */
class PolicyRuleDeleteTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        SqlCatalog.clear();
        SqlCatalog.loadText("kernel", Files.readString(
                Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        // T-17b：policy 键迁插件源
        SqlCatalog.loadText("policy", Files.readString(
                Path.of("app/backend/src/main/resources/modules/policy/sql/policy.sql"), StandardCharsets.UTF_8));
        Path root = TestTemp.dir("policy-rule-delete-test");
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
    void cleanTables() {
        db.execute("delete from pm_policy_rule");
    }

    private ScriptContext ctx(long profileId, long ruleId) {
        ScriptContext context = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "DELETE";
        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("profileId", String.valueOf(profileId));
        pathVars.put("ruleId", String.valueOf(ruleId));
        request.pathVars = pathVars;
        request.body = new LinkedHashMap<>();
        context.request = request;
        return context;
    }

    private static int code(Object envelope) {
        return (Integer) ((Map<?, ?>) envelope).get("code");
    }

    private long count() {
        return ((Number) db.one("select count(*) as c from pm_policy_rule").get("c")).longValue();
    }

    /** 在 profileId 名下建一条规则，返回其 id。 */
    private long seedRule(long profileId) {
        return db.insert(SqlCatalog.sql("policy.rule.insert"), List.of(
                profileId, "c-" + profileId, "BLOCK", "defect:transition", "requiredField",
                "", "BLOCK", "m", "", 1, "2026-01-01 00:00:00", "2026-01-01 00:00:00"));
    }

    @Test
    void deletesOwnRule() {
        long ruleId = seedRule(111);
        assertEquals(0, code(new PolicyRuleDelete().handle(ctx(111, ruleId))), "删本档案的规则应成功");
        assertEquals(0, count(), "规则应被删掉");
    }

    @Test
    void refusesToDeleteAnotherProfilesRule() {
        long ruleId = seedRule(111);
        assertEquals(1004, code(new PolicyRuleDelete().handle(ctx(222, ruleId))),
                "用别的档案路径删 → 1004（越权被拦）");
        assertEquals(1, count(), "规则应仍在——越权删除不得生效");
    }

    @Test
    void deletingMissingRuleReturnsNotFound() {
        assertEquals(1004, code(new PolicyRuleDelete().handle(ctx(1, 999999))));
    }
}
