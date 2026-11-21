package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.common.ApiException;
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
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 删除场景文件（{@link FileDelete}）的处理器层用例：真 SQLite + 真 SQL 目录 + 真 {@link LocalFileStore}。
 *
 * <p>删除是**不可逆**动作（L1）——钉三件事：行不在回 1004（不静默成功）、
 * 成功时**库里删行 + 盘上删文件**两件事都做、路径参数非法回 1001（不落 500）。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class FileDeleteTests {

    private static final long PROJECT = 3L;
    private static final String TYPE = "performance";
    private static final long SCENARIO = 21L;
    private static final long FILE_ID = 300L;

    private static Database database;
    private static DataAccess db;
    private static LocalFileStore files;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.scenarioFile.idPath")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/modules/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("file-delete-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("del.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
        db.execute("delete from perf_scenario_file");
    }

    @Test
    void fileIdMustBeNumeric() {
        int thrown = assertThrows(ApiException.class, () -> run("abc")).getCode();
        assertEquals(1001, thrown, "路径参数非法 → 1001，不是 500");
    }

    @Test
    void missingFileRejected() {
        assertEquals(1004, code(run(String.valueOf(999999L))), "文件不在 → 1004（不静默成功）");
    }

    @Test
    void deletesRowAndBlob() {
        String stored = files.save("perf/" + PROJECT + "/scenario-" + SCENARIO, "a.jmx",
                "内容".getBytes(StandardCharsets.UTF_8));
        db.execute("insert into perf_scenario_file (id, project_id, work_type, scenario_id, kind, filename,"
                        + " stored_path, size, creator, create_time) values (?, ?, ?, ?, 'JMX', 'a.jmx', ?, 3, 'x', '2026-01-01 00:00:00')",
                List.of(FILE_ID, PROJECT, TYPE, SCENARIO, stored));

        Map<String, Object> data = data(run(String.valueOf(FILE_ID)));
        assertEquals(Boolean.TRUE, data.get("deleted"));

        assertEquals(0, ((Number) db.one("select count(*) as c from perf_scenario_file").get("c")).intValue(),
                "库里删行");
        assertThrows(ApiException.class, () -> files.read(stored), "盘上删文件（再读即 1004）");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Object run(String fileId) {
        ScriptContext ctx = new ScriptContext(db, files);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        ctx.project = project;
        ctx.workType = TYPE;
        ServerRequest request = new ServerRequest();
        request.method = "DELETE";
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("fileId", fileId);
        ctx.request = request;
        return new FileDelete().handle(ctx);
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
