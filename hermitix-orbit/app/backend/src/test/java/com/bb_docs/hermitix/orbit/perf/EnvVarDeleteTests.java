package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.common.ApiException;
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
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 删除环境变量（{@link EnvVarDelete}）的处理器层用例：真 SQLite + 真 SQL 目录。
 *
 * <p>删除是**不可逆**动作（L1）——钉三件事：变量不在回 1004、路径参数非法回 1001、
 * 删除按 SQL **限定本项目的场景**（`deleteOwned`）——别项目的变量删不动（0 行 → 1004，不越界）。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class EnvVarDeleteTests {

    private static final long PROJECT = 4L;
    private static final String TYPE = "performance";
    private static final long SCENARIO = 31L;
    private static final long ENV_ID = 400L;

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.env.deleteOwned")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("env-var-delete-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("del.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from perf_scenario_env");
        db.execute("delete from perf_scenario");
        db.execute("insert into perf_scenario (id, project_id, work_type, name) values (?, ?, ?, '本场景')",
                List.of(SCENARIO, PROJECT, TYPE));
    }

    @Test
    void envIdMustBeNumeric() {
        int thrown = assertThrows(ApiException.class, () -> run("not-a-number")).getCode();
        assertEquals(1001, thrown, "路径参数非法 → 1001");
    }

    @Test
    void missingVariableRejected() {
        assertEquals(1004, code(run(String.valueOf(999999L))), "变量不在 → 1004");
    }

    @Test
    void deletesOwnedVariable() {
        seed(ENV_ID, SCENARIO, "HOST");

        Map<String, Object> data = data(run(String.valueOf(ENV_ID)));
        assertEquals(Boolean.TRUE, data.get("deleted"));
        assertEquals(0, count(), "行已删");
    }

    @Test
    void variableOfOtherProjectIsNotDeleted() {
        seed(ENV_ID, SCENARIO, "HOST");
        db.execute("update perf_scenario set project_id = ? where id = ?", List.of(999L, SCENARIO));

        assertEquals(1004, code(run(String.valueOf(ENV_ID))), "别项目的变量删不动 → 1004");
        assertEquals(1, count(), "越界不误删");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static void seed(long envId, long scenarioId, String key) {
        db.execute("insert into perf_scenario_env (id, scenario_id, env_key, env_value, create_time)"
                + " values (?, ?, ?, 'v', '2026-01-01 00:00:00')", List.of(envId, scenarioId, key));
    }

    private static Object run(String envId) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        ServerRequest request = new ServerRequest();
        request.method = "DELETE";
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("envId", envId);
        ctx.request = request;
        return new EnvVarDelete().handle(ctx);
    }

    private static int count() {
        return ((Number) db.one("select count(*) as c from perf_scenario_env").get("c")).intValue();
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
