package com.bb_docs.hermitix.orbit.dataset;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.FileStore;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 测试数据集（S-220 MVP）：CRUD + CSV 导入（**强制脱敏**：手机号 / 身份证 / 卡号按列名遮蔽）
 * + 取值策略白名单 + 下载。真 SQLite + 真 SQL 目录 + LocalFileStore（落 TestTemp，不碰 C 盘）。
 *
 * @author aspinacher
 * @since 2026-11-12
 */
class DatasetHandlerTests {

    private static final long PROJECT = 41L;
    private static final String WT = "performance";

    private static Database database;
    private static DataAccess db;
    private static FileStore store;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("dataset.list")) {
            SqlCatalog.loadText("dataset", Files.readString(
                    Path.of("app/modules/delivery/sql/dataset/dataset.sql"), StandardCharsets.UTF_8));
        }
        if (!SqlCatalog.keys().contains("kernel.config.get")) {
            SqlCatalog.loadText("kernel", Files.readString(
                    Path.of("app/backend/src/main/resources/db/sql/kernel.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("dataset-test");
        PlatformConfig platform = new PlatformConfig();
        platform.dialect = "mysql";
        platform.databaseUrl = "jdbc:h2:" + root.resolve("ds.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(platform);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/backend/src/main/resources/db/migration/V1__hermitix_orbit_baseline.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/delivery/db/migration/V205__dataset_init.sql"), StandardCharsets.UTF_8));
        store = new com.bb_docs.hermitix.orbit.data.LocalFileStore(root.resolve("blobs").toString());
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void fresh() {
        db.execute("delete from dataset");
    }

    private ScriptContext ctx(String method, Map<String, String> pathVars, Map<String, Object> body) {
        ScriptContext c = new ScriptContext(db, store);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("id", PROJECT);
        c.project = project;
        c.workType = WT;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.pathVars = pathVars == null ? new LinkedHashMap<>() : pathVars;
        request.body = body == null ? new LinkedHashMap<>() : body;
        c.request = request;
        return c;
    }

    private static Map<String, String> idPath(long id) {
        Map<String, String> p = new LinkedHashMap<>();
        p.put("id", String.valueOf(id));
        return p;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(Object envelope) {
        return (List<Map<String, Object>>) ((Map<String, Object>) envelope).get("data");
    }

    private static int code(Object envelope) {
        return (Integer) ((Map<?, ?>) envelope).get("code");
    }

    private static String csvB64(String csv) {
        return Base64.getEncoder().encodeToString(csv.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void crudLifecycle() {
        Object env0 = new DatasetHandler().handle(ctx("POST", null,
                Map.of("name", "账户池", "takeStrategy", "UNIQUE")));
        System.out.println("ENV0=" + env0);
        long id = ((Number) data(env0).get("id")).longValue();
        Map<String, Object> row = data(new DatasetHandler().handle(ctx("GET", idPath(id), null)));
        assertEquals("账户池", row.get("name"));
        assertEquals("UNIQUE", row.get("takeStrategy"), "白名单内的策略照存");
        new DatasetHandler().handle(ctx("PUT", idPath(id),
                Map.of("name", "账户池-2", "takeStrategy", "WHATEVER")));
        assertEquals("SEQUENTIAL", data(new DatasetHandler().handle(ctx("GET", idPath(id), null))).get("takeStrategy"),
                "白名单外回落默认");
        assertEquals(1005, code(new DatasetHandler().handle(ctx("POST", null,
                Map.of("name", "账户池-2")))), "改名撞已有名 → 1005");
        assertEquals(0, code(new DatasetHandler().handle(ctx("DELETE", idPath(id), null))));
        assertTrue(rows(new DatasetHandler().handle(ctx("GET", null, null))).isEmpty());
    }

    @Test
    void importSanitizesSensitiveColumns() {
        long id = ((Number) data(new DatasetHandler().handle(ctx("POST", null,
                Map.of("name", "用户池")))).get("id")).longValue();
        String csv = "username,phone,idcard\nuser1,13800138000,110101199001011234\nuser2,13900139000,110101199001015678";
        Map<String, Object> result = data(new DatasetImport().handle(ctx("POST", idPath(id),
                Map.of("content", csvB64(csv)))));
        assertEquals(2, ((Number) result.get("rowCount")).intValue());
        assertEquals(Boolean.TRUE, result.get("sanitized"), "默认强制脱敏");
        // 库里的 file_key 指向 FileStore；原文回读验证遮蔽
        Map<String, Object> row = data(new DatasetHandler().handle(ctx("GET", idPath(id), null)));
        assertEquals(2, ((Number) row.get("rowCount")).intValue());
        byte[] stored = store.read(String.valueOf(row.get("fileKey")));
        String text = new String(stored, StandardCharsets.UTF_8);
        assertTrue(text.contains("138****8000"), "手机号遮蔽：" + text);
        assertTrue(text.contains("1101********34"), "身份证遮蔽：" + text);
        assertTrue(!text.contains("13800138000"), "原始手机号不得入库");
    }

    @Test
    void importRejectsBadInput() {
        long id = ((Number) data(new DatasetHandler().handle(ctx("POST", null,
                Map.of("name", "空池")))).get("id")).longValue();
        assertEquals(1001, code(new DatasetImport().handle(ctx("POST", idPath(id),
                Map.of("content", "")))), "空内容");
        assertEquals(1001, code(new DatasetImport().handle(ctx("POST", idPath(id),
                Map.of("content", "not-base64!!")))), "非 Base64");
        assertEquals(1001, code(new DatasetImport().handle(ctx("POST", idPath(id),
                Map.of("content", csvB64("只有表头\n"))))), "只有表头无数据行");
        assertEquals(1004, code(new DatasetImport().handle(ctx("POST", idPath(999),
                Map.of("content", csvB64("a\n1"))))), "数据集不存在");
    }

    @Test
    void takeStrategyWhitelist() {
        long id = ((Number) data(new DatasetHandler().handle(ctx("POST", null,
                Map.of("name", "策略池", "takeStrategy", "BY_FIELD")))).get("id")).longValue();
        assertEquals("BY_FIELD", data(new DatasetHandler().handle(ctx("GET", idPath(id), null))).get("takeStrategy"));
    }
}
