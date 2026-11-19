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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 执行导出（{@link ExecutionExport}）：把「某次执行的脚本最新版 + 场景配置 + 运行参数」打成一个 zip，
 * 以 Base64 放进信封。真 SQLite + 真本地 FileStore 跑 handler。
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class ExecutionExportTests {

    private static final long PROJECT = 7L;
    private static final String TYPE = "performance";

    private static Database database;
    private static DataAccess db;
    private static LocalFileStore files;
    private static Path uploadRoot;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.execution.getRaw")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/plugins/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("execution-export-test");
        uploadRoot = root.resolve("uploads");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("export.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        files = new LocalFileStore(uploadRoot.toString());
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        for (String table : List.of("perf_script_version", "perf_execution", "perf_scenario")) {
            db.execute("delete from " + table);
        }
    }

    private static int scenarioSeq = 0;

    private static long seedScenario() {
        return db.insert("insert into perf_scenario (project_id, work_type, name, engine) values (?, ?, ?, 'jmeter')",
                List.of(PROJECT, TYPE, "冒烟脚本" + (++scenarioSeq)));
    }

    private static long seedExecution(long scenarioId) {
        return db.insert("insert into perf_execution (project_id, work_type, scenario_id, status, create_time)"
                + " values (?, ?, ?, 'DONE', '2026-11-05')", List.of(PROJECT, TYPE, scenarioId));
    }

    private static void seedVersion(long scenarioId, String filename, String storedPath) {
        db.insert("insert into perf_script_version (scenario_id, version, filename, stored_path, create_time)"
                + " values (?, 1, ?, ?, '2026-11-05')", List.of(scenarioId, filename, storedPath));
    }

    private static ScriptContext ctx(long executionId) {
        ScriptContext context = new ScriptContext(db, files);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        context.project = project;
        context.workType = TYPE;
        context.user = Map.of("username", "alice");
        ServerRequest request = new ServerRequest();
        request.method = "GET";
        request.pathVars = new LinkedHashMap<>(Map.of("id", String.valueOf(executionId)));
        context.request = request;
        return context;
    }

    private static int codeOf(Object envelope) {
        Object code = ((Map<?, ?>) envelope).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> dataOf(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    /** 把回传的 Base64 zip 解成「条目名 → 字节」。 */
    private static Map<String, byte[]> unzip(Object envelope) throws Exception {
        Map<String, Object> data = dataOf(envelope);
        byte[] raw = Base64.getDecoder().decode((String) data.get("content"));
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(raw))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                zip.transferTo(out);
                entries.put(entry.getName(), out.toByteArray());
            }
        }
        return entries;
    }

    @Test
    void missingExecutionReturns1004() {
        assertEquals(1004, codeOf(new ExecutionExport().handle(ctx(999999))));
    }

    @Test
    void exportsScenarioConfigWithoutScript() throws Exception {
        long scenarioId = seedScenario();
        long executionId = seedExecution(scenarioId);
        // 场景在，但没有任何脚本版本 → 不产出脚本条目，脚本名回落默认

        Object envelope = new ExecutionExport().handle(ctx(executionId));
        Map<String, Object> data = dataOf(envelope);
        assertEquals("execution-" + executionId + ".zip", data.get("filename"));

        Map<String, byte[]> entries = unzip(envelope);
        assertEquals(3, entries.size(), "无脚本时：scenario.json / execution.json / README.txt：" + entries.keySet());
        assertTrue(entries.containsKey("scenario.json"));
        assertTrue(entries.containsKey("execution.json"));
        assertTrue(entries.containsKey("README.txt"));
        assertTrue(new String(entries.get("README.txt"), StandardCharsets.UTF_8).contains("#" + executionId));
    }

    @Test
    void exportsScriptUsingVersionFilename() throws Exception {
        long scenarioId = seedScenario();
        long executionId = seedExecution(scenarioId);
        String key = files.save("perf/" + scenarioId, "pay.jmx", "jmx-content".getBytes(StandardCharsets.UTF_8));
        seedVersion(scenarioId, "pay.jmx", key);

        Object envelope = new ExecutionExport().handle(ctx(executionId));
        Map<String, byte[]> entries = unzip(envelope);
        assertTrue(entries.containsKey("pay.jmx"), "脚本以原文件名入包：" + entries.keySet());
        assertArrayEquals("jmx-content".getBytes(StandardCharsets.UTF_8), entries.get("pay.jmx"));
    }

    @Test
    void blankFilenameFallsBackToDefaultScriptName() throws Exception {
        long scenarioId = seedScenario();
        long executionId = seedExecution(scenarioId);
        String key = files.save("perf/" + scenarioId, "x.jmx", "bytes".getBytes(StandardCharsets.UTF_8));
        seedVersion(scenarioId, "   ", key);

        Map<String, byte[]> entries = unzip(new ExecutionExport().handle(ctx(executionId)));
        assertTrue(entries.containsKey("script.jmx"), "文件名空白 → 回落 script.jmx：" + entries.keySet());
    }

    @Test
    void duplicateEntryMakesExportFail() {
        long scenarioId = seedScenario();
        long executionId = seedExecution(scenarioId);
        String key = files.save("perf/" + scenarioId, "x.jmx", "bytes".getBytes(StandardCharsets.UTF_8));
        // 脚本文件名与固定条目 scenario.json 撞名 → zip 重复条目 → 导出失败（覆盖 catch 分支）
        seedVersion(scenarioId, "scenario.json", key);

        Object envelope = new ExecutionExport().handle(ctx(executionId));
        assertEquals(1500, codeOf(envelope), "重复条目应被兜成导出失败，而非崩请求");
        assertTrue(String.valueOf(((Map<?, ?>) envelope).get("message")).contains("导出失败"));
    }

    @Test
    void scenarioConfigJsonCarriesScenarioRow() throws Exception {
        long scenarioId = seedScenario();
        long executionId = seedExecution(scenarioId);

        Map<String, byte[]> entries = unzip(new ExecutionExport().handle(ctx(executionId)));
        String scenarioJson = new String(entries.get("scenario.json"), StandardCharsets.UTF_8);
        assertTrue(scenarioJson.contains("\"scenario\""), scenarioJson);
        String executionJson = new String(entries.get("execution.json"), StandardCharsets.UTF_8);
        assertTrue(executionJson.contains("\"execution\""), executionJson);
        assertTrue(executionJson.contains("\"groups\""), executionJson);
    }
}
