package com.bb_docs.hermitix.orbit.perf;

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
 * 场景环境变量保存（{@link EnvVarSave}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉两件事：变量名**必须**是合法标识符（`[A-Za-z_][A-Za-z0-9_]*`，否则命令渲染会撞 shell 变量语法），
 * 以及**同名覆盖**——同名再存走 update 而非插新行（否则变量表越存越乱、取值不知取哪条）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class EnvVarSaveTests {

    private static final long PROJECT = 1L;
    private static final String WORK_TYPE = "performance";
    private static final long SCENARIO = 7L;

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.env.update")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("env-var-save-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("env.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
    }

    @Test
    void rejectsBlankKey() {
        assertEquals(1001, code(save(Map.of("envKey", "  ", "envValue", "x"))));
        assertEquals(1001, code(save(Map.of("envValue", "x"))), "缺 envKey");
    }

    @Test
    void rejectsIllegalIdentifier() {
        assertEquals(1001, code(save(Map.of("envKey", "1abc", "envValue", "x"))), "不能以数字开头");
        assertEquals(1001, code(save(Map.of("envKey", "a-b", "envValue", "x"))), "连字符非法");
        assertEquals(1001, code(save(Map.of("envKey", "a b", "envValue", "x"))), "空格非法");
    }

    @Test
    void sameNameOverwritesInsteadOfDuplicating() {
        save(Map.of("envKey", "HOST", "envValue", "a"));
        Map<String, Object> out = data(save(Map.of("envKey", "HOST", "envValue", "b")));

        assertEquals("HOST", out.get("envKey"));
        assertEquals("b", out.get("envValue"));
        assertEquals(1, ((Number) db.one("select count(1) as c from perf_scenario_env").get("c")).intValue(),
                "同名覆盖，不插新行");
        assertEquals("b", db.one("select env_value as v from perf_scenario_env where env_key = 'HOST'").get("v"));
    }

    @Test
    void valueMayBeNull() {
        Map<String, Object> out = data(save(Map.of("envKey", "EMPTY")));
        assertNull(out.get("envValue"));
        assertNull(db.one("select env_value as v from perf_scenario_env where env_key = 'EMPTY'").get("v"));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Object save(Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = WORK_TYPE;
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("id", String.valueOf(SCENARIO));
        request.body = new LinkedHashMap<>(body);
        ctx.request = request;
        return new EnvVarSave().handle(ctx);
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
