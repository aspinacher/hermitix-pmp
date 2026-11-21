package com.bb_docs.hermitix.orbit.mock;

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

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 挡板**打包**（{@link MockTxnPackage}）——从 {@link MockInstanceTests} 拆出（按主题拆类，S-210）。
 *
 * <p><b>为什么拆</b>：打包是「**产物形状**」这件事（zip 根层是交易目录、
 * 文件名保留汉字），与「台账 CRUD」是两件事；放一起两个文件都超行数上限。</p>
 *
 * @author aspinacher
 * @since 2026-11-09
 */
class MockTxnPackageTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("mock.instance.list")) {
            SqlCatalog.loadText("mock", Files.readString(
                    Path.of("app/modules/mock/sql/mock.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("mock-package-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("mock.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/mock/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void freshScope() {
        db.execute("delete from mock_rule");
        db.execute("delete from mock_instance");
    }

    private static long instance(String name) {
        return db.insert("insert into mock_instance (name, system_code, project_id, node_id, http_port, "
                        + "work_dir, deploy_artifact_id, external, status, description, create_time, "
                        + "update_time, is_deleted) values (?, null, null, null, 11000, null, null, 0, "
                        + "'UNKNOWN', null, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)",
                java.util.Arrays.asList(name));
    }

    private static void rule(long instanceId, String name, String method, String path, int status, String respBody) {
        db.insert("insert into mock_rule (instance_id, name, method, path, resp_status, resp_headers, "
                        + "resp_body, delay_ms, enabled, order_index, create_time, update_time, is_deleted) "
                        + "values (?, ?, ?, ?, ?, null, ?, 0, 1, 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)",
                java.util.Arrays.asList(instanceId, name, method, path, status, respBody));
    }

    private ScriptContext context(String method, Map<String, String> pathVars) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.pathVars = pathVars == null ? new LinkedHashMap<>() : pathVars;
        ctx.request = request;
        return ctx;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    private static int code(Object envelope) {
        return (Integer) ((Map<?, ?>) envelope).get("code");
    }

    /** 解 zip：entry 名 → 文本内容。 */
    private static Map<String, String> unzip(String base64) throws Exception {
        Map<String, String> entries = new LinkedHashMap<>();
        byte[] bytes = Base64.getDecoder().decode(base64);
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entries.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return entries;
    }

    @Test
    void packageBuildsGroupZipWithTransactionDirsAtRoot() throws Exception {
        long pay = instance("pay");
        rule(pay, "order", "GET", "/api/order/query", 200, "{\"code\":0,\"msg\":\"ok\"}");
        rule(pay, "refund", "POST", "/api/refund", 500, "{\"code\":9,\"msg\":\"fail\"}");

        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("id", String.valueOf(pay));
        Map<String, Object> result = data(new MockTxnPackage().handle(context("GET", pathVars)));
        assertEquals("pay.zip", result.get("fileName"));
        assertEquals(2, result.get("txnCount"));

        Map<String, String> entries = unzip((String) result.get("content"));
        // 根层直接是交易目录（disguiser 要求，不能多包一层组名）
        assertTrue(entries.keySet().equals(
                        new TreeSet<>(Set.of("order/transaction.yaml", "order/main.groovy",
                                "refund/transaction.yaml", "refund/main.groovy"))),
                "zip 根层应直接是交易目录，实际：" + entries.keySet());
        assertTrue(entries.get("order/transaction.yaml").contains("method: GET"));
        assertTrue(entries.get("order/transaction.yaml").contains("path: /api/order/query"));
        assertTrue(entries.get("order/main.groovy").contains("response.status(200).body('{\"code\":0,\"msg\":\"ok\"}')"));
        assertTrue(entries.get("refund/main.groovy").contains("response.status(500)"));

        // 实例名是中文（S-85 四字命名常态）：zip 文件名应保留汉字，不能被白名单剔成 "_"
        long cjk = instance("征信挡板");
        rule(cjk, "查询", "GET", "/api/q", 200, "{}");
        pathVars.put("id", String.valueOf(cjk));
        Map<String, Object> cjkResult = data(new MockTxnPackage().handle(context("GET", pathVars)));
        assertEquals("征信挡板.zip", cjkResult.get("fileName"));
    }

    @Test
    void packageRejectsUnknownInstanceAndEmptyRules() {
        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("id", "99999");
        assertEquals(1004, code(new MockTxnPackage().handle(context("GET", pathVars))));

        long empty = instance("空实例");
        pathVars.put("id", String.valueOf(empty));
        assertEquals(1004, code(new MockTxnPackage().handle(context("GET", pathVars))),
                "没有可打包的规则应 1004");
    }
}
