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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 跨场景复制文件（{@link ScenarioFileCopy}）的处理器层用例：真 SQLite + 真 SQL 目录 + 真 {@link LocalFileStore}。
 *
 * <p>把本项目其它场景的文件拷到本场景：读原内容、另存一份、记一条本场景的文件。逐分支钉住——
 * 场景 / 文件不存在 1004、缺 fileId 1001、跨场景复制落新行、源已属本场景则**幂等**返回不复制。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class ScenarioFileCopyTests {

    private static final long PROJECT = 5L;
    private static final String TYPE = "performance";
    private static final long SCENARIO = 66L;
    private static final long OTHER_SCENARIO = 88L;
    private static final long SOURCE_FILE = 200L;

    private static Database database;
    private static DataAccess db;
    private static LocalFileStore files;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.scenarioFile.detailScoped")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("file-copy-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("copy.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
    void reseed() {
        for (String table : List.of("perf_scenario", "perf_scenario_file")) {
            db.execute("delete from " + table);
        }
        db.execute("insert into perf_scenario (id, project_id, work_type, name) values (?, ?, ?, '本场景')",
                List.of(SCENARIO, PROJECT, TYPE));
    }

    @Test
    void missingScenarioOrFileRejected() {
        assertEquals(1004, code(run(999L, SOURCE_FILE)), "场景不存在");
        assertEquals(1004, code(run(SCENARIO, 999999L)), "文件不存在");
    }

    @Test
    void fileIdRequired() {
        assertEquals(1001, code(run(SCENARIO, null)), "缺 fileId");
    }

    @Test
    void copiesFileFromOtherScenario() {
        seedSource(OTHER_SCENARIO, "src.jmx", "示例脚本内容");

        Map<String, Object> data = data(run(SCENARIO, SOURCE_FILE));
        assertEquals(Boolean.TRUE, data.get("copied"));
        long newId = ((Number) data.get("id")).longValue();
        assertTrue(newId != SOURCE_FILE && newId > 0, "复制应产生新文件行");

        Map<String, Object> row = db.one("select scenario_id, kind, filename, stored_path, creator from"
                + " perf_scenario_file where id = ?", List.of(newId));
        assertEquals(SCENARIO, ((Number) row.get("scenario_id")).longValue(), "落到本场景");
        assertEquals("JMX", row.get("kind"));
        assertEquals("src.jmx", row.get("filename"));
        assertEquals("alice", row.get("creator"));
        assertEquals("示例脚本内容",
                new String(files.read((String) row.get("stored_path")), StandardCharsets.UTF_8), "正文应复制落盘");
    }

    @Test
    void sourceAlreadyInThisScenarioIsIdempotent() {
        seedSource(SCENARIO, "here.jmx", "内容");

        Map<String, Object> data = data(run(SCENARIO, SOURCE_FILE));
        assertEquals(Boolean.FALSE, data.get("copied"), "源已属本场景 → 不重复复制");
        assertEquals(SOURCE_FILE, ((Number) data.get("id")).longValue());
        assertEquals("here.jmx", data.get("filename"));
        assertEquals(1, count("select count(*) as c from perf_scenario_file"), "没有产生新文件行");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static void seedSource(long scenarioId, String name, String content) {
        String stored = files.save("perf/" + PROJECT + "/scenario-" + scenarioId, name,
                content.getBytes(StandardCharsets.UTF_8));
        db.execute("insert into perf_scenario_file (id, project_id, work_type, scenario_id, kind, filename,"
                        + " stored_path, size, creator, create_time) values (?, ?, ?, ?, 'JMX', ?, ?, ?, 'alice', '2026-01-01 00:00:00')",
                List.of(SOURCE_FILE, PROJECT, TYPE, scenarioId, name, stored, content.length()));
    }

    private static Object run(long scenarioId, Long fileId) {
        ScriptContext ctx = new ScriptContext(db, files);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        ctx.user = user;
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.pathVars = new LinkedHashMap<>(Map.of("id", String.valueOf(scenarioId)));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fileId", fileId);
        request.body = body;
        ctx.request = request;
        return new ScenarioFileCopy().handle(ctx);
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
