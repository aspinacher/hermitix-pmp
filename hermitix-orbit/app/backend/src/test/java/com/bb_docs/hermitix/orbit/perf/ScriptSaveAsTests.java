package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.LocalFileStore;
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
 * 脚本**另存为**（{@link ScriptSaveAs}）的处理器层用例：真 SQLite + 真 SQL 目录 + 真 {@link LocalFileStore}，直调 handler。
 *
 * <p>不同于「保存」（只加版本），另存会**新建一条脚本文件**再记为当前版本。逐分支钉住——
 * 场景不存在 1004 / 文件名与内容必填 1001 / 同场景同名文件 1001 / 成功路径（落文件 + 记版本 +
 * 更新场景当前脚本 + 返回体）/ 第二次另存版本递增 / 无用户时 creator 落 null。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class ScriptSaveAsTests {

    private static final long PROJECT = 5L;
    private static final String TYPE = "performance";
    private static final long SCENARIO = 66L;

    private static Database database;
    private static DataAccess db;
    private static LocalFileStore files;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.scenario.idExists")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/plugins/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("script-save-as-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("save-as.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        files = new LocalFileStore(root.resolve("uploads").toString());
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
    }

    // ── 守卫 ────────────────────────────────────────────────────────────

    @Test
    void missingScenarioReturns1004() {
        assertEquals(1004, code(handle(999L, "s.jmx", "abc")), "场景不存在 → 1004");
    }

    @Test
    void validatesFilenameAndContent() {
        assertEquals(1001, code(handle(SCENARIO, null, "abc")), "缺文件名 → 1001");
        assertEquals(1001, code(handle(SCENARIO, "   ", "abc")), "空白文件名 → 1001");
        assertEquals(1001, code(handle(SCENARIO, "s.jmx", null)), "缺内容 → 1001");
        assertEquals(1001, code(handle(SCENARIO, "s.jmx", "   ")), "空白内容 → 1001");
    }

    @Test
    void rejectsDuplicateFilenameInSameScenario() {
        db.execute("insert into perf_scenario_file (project_id, work_type, scenario_id, kind, filename,"
                        + " stored_path, size, creator, create_time) values (?, ?, ?, 'JMX', 'dup.jmx', 'x', 1, 'x', '2026-01-01 00:00:00')",
                List.of(PROJECT, TYPE, SCENARIO));

        assertEquals(1001, code(handle(SCENARIO, "dup.jmx", "abc")), "本场景已有同名文件 → 1001");
    }

    // ── 成功路径 ────────────────────────────────────────────────────────

    @Test
    void saveAsCreatesFileVersionAndUpdatesScenario() {
        Map<String, Object> data = data(handle(SCENARIO, "s.jmx", "abc"));
        long fileId = ((Number) data.get("fileId")).longValue();
        assertTrue(fileId > 0);
        assertEquals(1, ((Number) data.get("version")).intValue(), "首个版本");
        assertEquals("s.jmx", data.get("filename"));

        Map<String, Object> fileRow = db.one(
                "select kind, filename, stored_path, size, creator from perf_scenario_file where id = ?", List.of(fileId));
        assertEquals("JMX", fileRow.get("kind"));
        assertEquals(3L, ((Number) fileRow.get("size")).longValue());
        assertEquals("alice", fileRow.get("creator"));
        assertEquals("abc", new String(files.read((String) fileRow.get("stored_path")), StandardCharsets.UTF_8),
                "正文应落盘");

        Map<String, Object> versionRow = db.one(
                "select version, filename, note, creator from perf_script_version where scenario_id = ?", List.of(SCENARIO));
        assertEquals(1, ((Number) versionRow.get("version")).intValue());
        assertEquals("s.jmx", versionRow.get("filename"));
        assertEquals("另存为", versionRow.get("note"));
        assertEquals("alice", versionRow.get("creator"));

        Map<String, Object> scenario = db.one("select script_path from perf_scenario where id = ?", List.of(SCENARIO));
        assertEquals(fileRow.get("stored_path"), scenario.get("script_path"), "场景当前脚本指向新文件");
    }

    @Test
    void secondSaveAsIncrementsVersionToTwo() {
        handle(SCENARIO, "s.jmx", "abc");
        assertEquals(2, ((Number) data(handle(SCENARIO, "t.jmx", "xyz")).get("version")).intValue(),
                "已有版本 1 → 第二次另存为版本 2");
        assertEquals(2, count("select count(*) as c from perf_script_version"), "两次另存 → 两条版本");
    }

    @Test
    void creatorIsNullWithoutUser() {
        Map<String, Object> data = data(handle(SCENARIO, "s.jmx", "abc", false));
        long fileId = ((Number) data.get("fileId")).longValue();
        Map<String, Object> fileRow = db.one("select creator from perf_scenario_file where id = ?", List.of(fileId));
        assertNull(fileRow.get("creator"), "无用户 → creator 落 null");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Object handle(long scenarioId, String filename, String content) {
        return handle(scenarioId, filename, content, true);
    }

    private static Object handle(long scenarioId, String filename, String content, boolean withUser) {
        ScriptContext ctx = new ScriptContext(db, files);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        if (withUser) {
            Map<String, Object> user = new LinkedHashMap<>();
            user.put("username", "alice");
            ctx.user = user;
        }
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars = new LinkedHashMap<>(Map.of("id", String.valueOf(scenarioId)));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("filename", filename);
        body.put("content", content);
        request.body = body;
        ctx.request = request;
        return new ScriptSaveAs().handle(ctx);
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
