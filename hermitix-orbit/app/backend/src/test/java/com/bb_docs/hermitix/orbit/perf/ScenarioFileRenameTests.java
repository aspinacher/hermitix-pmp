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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 重命名场景文件（{@link ScenarioFileRename}）的处理器层用例：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>重点是「改名要**连最新脚本版本的文件名一起改**」——因为「当前脚本」是按文件名匹配的，
 * 光改文件名会把 active 标记弄丢。逐分支钉住——场景 / 文件不存在 1004、文件名必填 1001、
 * 同名 1001、同名原样回（幂等）、成功改名并同步最新版本、无版本行时跳过同步。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class ScenarioFileRenameTests {

    private static final long PROJECT = 5L;
    private static final String TYPE = "performance";
    private static final long SCENARIO = 66L;
    private static final long FILE = 100L;

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.scenarioFile.rename")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("file-rename-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("rename.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
    void reseed() {
        for (String table : List.of("perf_scenario", "perf_scenario_file", "perf_script_version")) {
            db.execute("delete from " + table);
        }
        db.execute("insert into perf_scenario (id, project_id, work_type, name) values (?, ?, ?, '场景')",
                List.of(SCENARIO, PROJECT, TYPE));
        addFile(FILE, "old.jmx");
    }

    @Test
    void missingScenarioOrFileRejected() {
        assertEquals(1004, code(run(999L, FILE, "new.jmx")), "场景不存在");
        assertEquals(1004, code(run(SCENARIO, 999999L, "new.jmx")), "文件不存在");
    }

    @Test
    void filenameRequiredAndNonBlank() {
        assertEquals(1001, code(run(SCENARIO, FILE, null)), "缺文件名");
        assertEquals(1001, code(run(SCENARIO, FILE, "   ")), "空白文件名");
    }

    @Test
    void sameNameReturnsOkWithoutRenaming() {
        Map<String, Object> data = data(run(SCENARIO, FILE, "  old.jmx  "));
        assertEquals(FILE, ((Number) data.get("id")).longValue());
        assertEquals("old.jmx", data.get("filename"));
    }

    @Test
    void duplicateNameRejected() {
        addFile(101L, "other.jmx");
        assertEquals(1001, code(run(SCENARIO, FILE, "other.jmx")), "本场景已有同名文件");
    }

    @Test
    void renameSyncsLatestScriptVersionFilename() {
        db.execute("insert into perf_script_version (scenario_id, version, filename, stored_path, note, creator,"
                + " create_time) values (?, 1, 'old.jmx', 'x', '保存', 'alice', '2026-11-02 00:00:00')", List.of(SCENARIO));

        assertEquals(0, code(run(SCENARIO, FILE, "new.jmx")));
        assertEquals("new.jmx", filenameOf(FILE), "文件行改名");
        assertEquals("new.jmx", String.valueOf(db.one(
                        "select filename from perf_script_version where scenario_id = ? and version = 1",
                        List.of(SCENARIO)).get("filename")),
                "最新版本的文件名同步改（保持 active 匹配）");
    }

    @Test
    void renameWithoutVersionRowSkipsSync() {
        assertEquals(0, code(run(SCENARIO, FILE, "new.jmx")));
        assertEquals("new.jmx", filenameOf(FILE));
        assertEquals(0, count("select count(*) as c from perf_script_version"), "没有版本行，无事可同步");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static void addFile(long id, String name) {
        db.execute("insert into perf_scenario_file (id, project_id, work_type, scenario_id, kind, filename,"
                        + " stored_path, size, creator, create_time) values (?, ?, ?, ?, 'JMX', ?, 'x', 1, 'alice', '2026-01-01 00:00:00')",
                List.of(id, PROJECT, TYPE, SCENARIO, name));
    }

    private static String filenameOf(long id) {
        return String.valueOf(db.one("select filename from perf_scenario_file where id = ?", List.of(id)).get("filename"));
    }

    private static Object run(long scenarioId, long fileId, String filename) {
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
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("id", String.valueOf(scenarioId));
        vars.put("fileId", String.valueOf(fileId));
        request.pathVars = vars;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("filename", filename);
        request.body = body;
        ctx.request = request;
        return new ScenarioFileRename().handle(ctx);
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
