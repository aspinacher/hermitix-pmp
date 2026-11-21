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

/**
 * 提交脚本工作副本成版本（{@link ScriptCommit} / {@link ScriptDraft}）的处理器层用例：
 * 真 SQLite + 真 SQL 目录 + 真 {@link LocalFileStore}。
 *
 * <p>点「保存」的语义：工作副本**成一版**脚本、**清空**工作副本；无未保存改动则 `committed=false`（**幂等**）。
 * 钉住：场景不在 1004、无副本不产版本、有副本则版本号 +1 且正文落盘、`note` 缺省「保存」、
 * 副本无文件名回落 `scenario.jmx`；并直调 {@link ScriptDraft#current} 钉「**工作副本优先、否则回落已上传 .jmx**」。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class ScriptCommitTests {

    private static final long PROJECT = 6L;
    private static final String TYPE = "performance";
    private static final long SCENARIO = 41L;

    private static Database database;
    private static DataAccess db;
    private static LocalFileStore files;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.scriptDraft.get")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("script-commit-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("commit.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        files = new LocalFileStore(root.resolve("uploads").toString());
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        for (String table : List.of("perf_scenario_script_draft", "perf_script_version",
                "perf_scenario_active_script", "perf_scenario_file", "perf_scenario")) {
            db.execute("delete from " + table);
        }
        db.execute("insert into perf_scenario (id, project_id, work_type, name) values (?, ?, ?, '本场景')",
                List.of(SCENARIO, PROJECT, TYPE));
    }

    @Test
    void missingScenarioRejected() {
        db.execute("delete from perf_scenario");
        assertEquals(1004, code(run(Map.of())), "场景不在 → 1004");
    }

    @Test
    void commitWithoutDraftReportsNotCommitted() {
        Map<String, Object> data = data(run(Map.of()));
        assertEquals(Boolean.FALSE, data.get("committed"), "无未保存改动 → 幂等");
        assertEquals(-1, ((Number) data.get("version")).intValue());
        assertEquals(0, count("perf_script_version"), "不产版本");
    }

    @Test
    void commitsDraftAsVersionAndClearsIt() {
        seedDraft("a.jmx", "<x/>");

        Map<String, Object> data = data(run(Map.of()));
        assertEquals(Boolean.TRUE, data.get("committed"));
        assertEquals(1, ((Number) data.get("version")).intValue(), "首版 = 1");

        Map<String, Object> row = db.one("select version, filename, stored_path as stored, note, creator from"
                + " perf_script_version where scenario_id = ?", List.of(SCENARIO));
        assertEquals(1, ((Number) row.get("version")).intValue());
        assertEquals("a.jmx", row.get("filename"));
        assertEquals("保存", row.get("note"), "note 缺省「保存」");
        assertEquals("alice", row.get("creator"));
        assertEquals("<x/>", new String(files.read((String) row.get("stored")), StandardCharsets.UTF_8),
                "正文落盘");
        assertEquals(0, count("perf_scenario_script_draft"), "提交后清空工作副本");
    }

    @Test
    void commitNoteUsedWhenProvided() {
        seedDraft("a.jmx", "<x/>");

        assertEquals(Boolean.TRUE, data(run(Map.of("note", "手工保存"))).get("committed"));
        assertEquals("手工保存", db.one("select note from perf_script_version where scenario_id = ?",
                List.of(SCENARIO)).get("note"));
    }

    @Test
    void blankDraftFilenameFallsBackToScenarioJmx() {
        seedDraft(null, "<x/>");

        data(run(Map.of()));
        assertEquals("scenario.jmx", db.one("select filename from perf_script_version where scenario_id = ?",
                List.of(SCENARIO)).get("filename"), "副本无文件名 → 回落 scenario.jmx");
    }

    @Test
    void currentPrefersDraftThenUploadedJmx() {
        ScriptContext ctx = ctx();

        assertNull(ScriptDraft.current(ctx, SCENARIO, PROJECT, TYPE), "既无副本也无上传脚本 → null");

        String stored = files.save("perf/" + PROJECT + "/scenario-" + SCENARIO, "up.jmx",
                "<up/>".getBytes(StandardCharsets.UTF_8));
        db.execute("insert into perf_scenario_file (project_id, work_type, scenario_id, kind, filename,"
                        + " stored_path, size, creator, create_time) values (?, ?, ?, 'JMX', 'up.jmx', ?, 5, 'x', '2026-01-01 00:00:00')",
                List.of(PROJECT, TYPE, SCENARIO, stored));
        Map<String, Object> fromFile = ScriptDraft.current(ctx, SCENARIO, PROJECT, TYPE);
        assertEquals("up.jmx", fromFile.get("filename"));
        assertEquals("<up/>", fromFile.get("content"), "无副本 → 回落已上传 .jmx");

        seedDraft("draft.jmx", "<draft/>");
        Map<String, Object> fromDraft = ScriptDraft.current(ctx, SCENARIO, PROJECT, TYPE);
        assertEquals("draft.jmx", fromDraft.get("filename"));
        assertEquals("<draft/>", fromDraft.get("content"), "有副本 → 编辑器所见即所编");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static void seedDraft(String filename, String content) {
        db.execute("insert into perf_scenario_script_draft (scenario_id, filename, content, update_time)"
                + " values (?, ?, ?, '2026-01-01 00:00:00')", java.util.Arrays.asList(SCENARIO, filename, content));
    }

    private static Object run(Map<String, Object> body) {
        ScriptContext ctx = ctx();
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("id", String.valueOf(SCENARIO));
        request.body = new LinkedHashMap<>(body);
        ctx.request = request;
        return new ScriptCommit().handle(ctx);
    }

    private static ScriptContext ctx() {
        ScriptContext ctx = new ScriptContext(db, files);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        ctx.user = user;
        return ctx;
    }

    private static int count(String table) {
        return ((Number) db.one("select count(*) as c from " + table).get("c")).intValue();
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
