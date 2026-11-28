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
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link PolicyEngine} 测试共用夹具：真 SQLite + 真 SQL 目录（与 {@code DefectCrudTests} 同法，不 mock）
 * + 建档 / 建规则 / 造上下文 / 断言违规的小工具。
 *
 * <p>拆出来是因为用例已过百行上限（合规「单文件 ≤ 500 行」）——核心求值用例留
 * {@link PolicyEngineTests}、分支/守卫用例进 {@link PolicyEngineBranchesTests}，共用本类。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
abstract class PolicyEngineTestBase {

    static final ObjectMapper JSON = new ObjectMapper();
    static final long PROJECT = 1L;
    static final String TYPE = "functional";
    static Database database;
    static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        SqlCatalog.clear();
        if (!SqlCatalog.keys().contains("kernel.config.all")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        SqlCatalog.loadText("defect", Files.readString(
                Path.of("app/modules/defect/sql/defect/defect.sql"), StandardCharsets.UTF_8));
        // T-17b：policy 键迁插件源，策略规则随插件装载（引擎读插件源；未装载＝放行）
        if (!SqlCatalog.keys().contains("policy.profile.list")) {
            SqlCatalog.loadText("policy", Files.readString(
                    Path.of("app/backend/src/main/resources/modules/policy/sql/policy.sql"), StandardCharsets.UTF_8));
        }

        Path root = TestTemp.dir("policy-engine-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("policy.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/defect/db/migration/V1__defect_init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/modules/policy/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    /** 每条用例前清空策略表，避免跨用例数据污染。 */
    @BeforeEach
    void cleanTables() {
        db.execute("delete from pm_policy_rule");
        db.execute("delete from pm_policy_profile");
        db.execute("delete from m11_defect_link");
        db.execute("delete from m11_defect");
    }

    /** 插一条规范档，返回其 id。 */
    static long insertProfile(String scope, Long projectId, String workType, String name, String strictness) {
        Map<String, Object> profile = new LinkedHashMap<>();
        profile.put("scope", scope);
        profile.put("project_id", projectId);
        profile.put("work_type", workType);
        profile.put("name", name);
        profile.put("enabled", 1);
        return db.insert(
                "insert into pm_policy_profile (scope, project_id, work_type, name, enabled, create_time, update_time) " +
                        "values (?, ?, ?, ?, ?, '2026-01-01 00:00:00', '2026-01-01 00:00:00')",
                new java.util.ArrayList<>(java.util.Arrays.asList(scope, projectId, workType, name, 1)));
    }

    /** 插一条规则。 */
    static void insertRule(long profileId, String code, String type, String target, String predicate,
                           String params, String strictness, String message) {
        db.insert(
                "insert into pm_policy_rule (profile_id, code, type, target, predicate, params, strictness, message, " +
                        "enabled, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?, ?, 1, " +
                        "'2026-01-01 00:00:00', '2026-01-01 00:00:00')",
                new java.util.ArrayList<>(java.util.Arrays.asList(profileId, code, type, target, predicate, params,
                        strictness, message)));
    }

    /** 构造一个脚本上下文（项目已选、工作类型已填、请求体可控）。 */
    static ScriptContext context(Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        ctx.user = user;
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.body = body == null ? new LinkedHashMap<>() : body;
        ctx.request = request;
        return ctx;
    }

    static void assertViolation(List<Violation> violations, String code, String strictness) {
        assertTrue(violations.stream()
                .anyMatch(v -> v.ruleCode.equals(code) && v.strictness.equalsIgnoreCase(strictness)),
                "期望违规 code=" + code + " strictness=" + strictness);
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> envelope(Object raw) {
        return (Map<String, Object>) raw;
    }
}
