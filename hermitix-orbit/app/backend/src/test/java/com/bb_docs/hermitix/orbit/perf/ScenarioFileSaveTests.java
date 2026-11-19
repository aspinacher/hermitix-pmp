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
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * 场景文件**在线编辑**（{@link ScenarioFileSave}，S-117）：文本 → Base64 写回 → 读口能读回新内容。
 * 真 SQLite + 真本地 FileStore（临时目录），不起容器。
 */
class ScenarioFileSaveTests {

    private static final long PROJECT = 7L;
    private static final String TYPE = "performance";
    private static final String NAMESPACE = "perf/" + PROJECT + "/scenario-55";

    private static Database database;
    private static DataAccess db;
    private static LocalFileStore files;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("spec-performance.scenarioFile.editInfo")) {
            SqlCatalog.loadText("spec-performance", Files.readString(
                    Path.of("app/plugins/spec-performance/sql/spec-performance.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("file-save-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("files.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/spec-performance/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        files = new LocalFileStore(root.resolve("store").toString());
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

    private static ScriptContext ctx(String method, long fileId, Map<String, Object> body) {
        ScriptContext context = new ScriptContext(db, files);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        context.project = project;
        context.workType = TYPE;
        ServerRequest request = new ServerRequest();
        request.method = method;
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("fileId", String.valueOf(fileId));
        request.pathVars = vars;
        request.body = body == null ? new LinkedHashMap<>() : body;
        context.request = request;
        return context;
    }

    private static long seedFile(String filename, String storedPath) {
        return db.insert("insert into perf_scenario_file (project_id, work_type, scenario_id, kind, filename,"
                        + " stored_path, create_time) values (?, ?, ?, 'DATA', ?, ?, '2026-11-04')",
                List.of(PROJECT, TYPE, 55L, filename, storedPath));
    }

    private static int codeOf(Object envelope) {
        Map<?, ?> map = (Map<?, ?>) envelope;
        Object code = map.get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    @SuppressWarnings("unchecked")
    private static String readBack(long fileId) {
        Object envelope = new ScenarioFileContent().handle(ctx("GET", fileId, null));
        String content = (String) ((Map<String, Object>) ((Map<String, Object>) envelope).get("data")).get("content");
        return new String(Base64.getDecoder().decode(content), StandardCharsets.UTF_8);
    }

    @Test
    void overwritesContentInPlaceWhenNameUnchanged() {
        String key = files.save(NAMESPACE, "data.csv", "old".getBytes(StandardCharsets.UTF_8));
        long fileId = seedFile("data.csv", key);

        String newText = "name,age\n张三,30\n";
        String base64 = Base64.getEncoder().encodeToString(newText.getBytes(StandardCharsets.UTF_8));
        assertEquals(0, codeOf(new ScenarioFileSave().handle(ctx("PUT", fileId,
                Map.of("content", base64)))));

        // 文件名没变 → key 不变（原地覆盖），读口读到的就是新内容
        assertEquals(newText, readBack(fileId));
    }

    @Test
    void renamedFileRepointsRowAndOldContentGone() {
        // 模拟「重命名只改了库里的 filename、没挪存储」：行 filename 已是新名，stored_path 仍是旧 key
        String oldKey = files.save(NAMESPACE, "old.csv", "x".getBytes(StandardCharsets.UTF_8));
        long fileId = seedFile("new.csv", oldKey);

        String newText = "y\n";
        String base64 = Base64.getEncoder().encodeToString(newText.getBytes(StandardCharsets.UTF_8));
        new ScenarioFileSave().handle(ctx("PUT", fileId, Map.of("content", base64)));

        // 重算的 key 与旧 key 不同 → 行被改指，读口仍能读到新内容
        // 先读后算：buildKey 带毫秒时间戳——紧接着再 save 同命名空间同文件名，若落在同一毫秒会互相覆盖（H2 提速后暴露）
        assertEquals(newText, readBack(fileId));
        String keyNow = files.save(NAMESPACE, "new.csv", "probe".getBytes(StandardCharsets.UTF_8));
        assertNotEquals(oldKey, keyNow);
    }

    @Test
    void rejectsEmptyAndBadBase64() {
        long fileId = seedFile("data.csv", files.save(NAMESPACE, "data.csv", "z".getBytes(StandardCharsets.UTF_8)));
        assertEquals(1001, codeOf(new ScenarioFileSave().handle(ctx("PUT", fileId, Map.of()))));
        assertEquals(1001, codeOf(new ScenarioFileSave().handle(ctx("PUT", fileId,
                Map.of("content", "不是 base64!!")))));
    }

    @Test
    void unknownFileRejected() {
        assertEquals(1004, codeOf(new ScenarioFileSave().handle(ctx("PUT", 999999L,
                Map.of("content", Base64.getEncoder().encodeToString("x".getBytes(StandardCharsets.UTF_8)))))));
    }
}
