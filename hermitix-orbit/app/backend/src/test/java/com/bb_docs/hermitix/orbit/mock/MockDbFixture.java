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

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 挡板测试的**数据库夹具基类**（S-98b 遗留②：MockInstanceTests 拆分时抽出——
 * 实例/脚本两组测试共用同一套真 SQLite + 真 SQL 目录夹具与信封辅助）。
 * JUnit 类级生命周期在父类静态方法上照常生效；子类只写 @Test。
 */
abstract class MockDbFixture {

    protected static Database database;
    protected static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("mock.instance.list")) {
            SqlCatalog.loadText("mock", Files.readString(
                    Path.of("app/modules/mock/sql/mock.sql"), StandardCharsets.UTF_8));
        }
        // P5/S-215 池合并：成员校验读 ops_pool_node → ops 的 schema 与 SQL 目录也要装
        if (!SqlCatalog.keys().contains("pool.list")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/modules/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("mock-instance-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("mock.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/mock/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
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
        db.execute("delete from ops_pool_node");
        db.execute("delete from ops_pool_sched");
        db.execute("delete from ops_pool");
    }

    protected static long instance(String name) {
        return db.insert("insert into mock_instance (name, system_code, project_id, node_id, http_port, "
                        + "work_dir, deploy_artifact_id, external, status, description, create_time, "
                        + "update_time, is_deleted) values (?, null, null, null, 11000, null, null, 0, "
                        + "'UNKNOWN', null, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)",
                java.util.Arrays.asList(name));
    }

    protected static void rule(long instanceId, String name, String method, String path, int status, String respBody) {
        db.insert("insert into mock_rule (instance_id, name, method, path, resp_status, resp_headers, "
                        + "resp_body, delay_ms, enabled, order_index, create_time, update_time, is_deleted) "
                        + "values (?, ?, ?, ?, ?, null, ?, 0, 1, 0, '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)",
                java.util.Arrays.asList(instanceId, name, method, path, status, respBody));
    }

    protected ScriptContext context(String method, Map<String, String> pathVars, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.pathVars = pathVars == null ? new LinkedHashMap<>() : pathVars;
        request.body = body == null ? new LinkedHashMap<>() : body;
        ctx.request = request;
        return ctx;    }

    @SuppressWarnings("unchecked")
    protected static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    /**
     * GET **实例列表**：信封 data 是 {@code {list, total}}（S-225 起分页）。
     *
     * <p><b>形状变了</b>：此前是**裸数组**（`data` 直接就是行数组），
     * 改成 `ctx.db.page(...)` 后是 {@code {list,total}}——与平台多数列表接口同形。</p>
     */
    @SuppressWarnings("unchecked")
    protected static List<Map<String, Object>> rows(Object envelope) {
        Map<String, Object> data = data(envelope);
        return (List<Map<String, Object>>) data.get("list");
    }

    /**
     * GET **规则列表**（{@code /instances/{id}/rules}）：仍是**裸数组**。
     *
     * <p><b>两个列表接口形状不同</b>——正是记忆里那条「列表接口形状不统一」的坑。
     * 规则列表没加分页（一个实例的交易数有限），故保持原样。</p>
     */
    @SuppressWarnings("unchecked")
    protected static List<Map<String, Object>> ruleRows(Object envelope) {
        return (List<Map<String, Object>>) ((Map<String, Object>) envelope).get("data");
    }

    /** 列表的**总数**（分页用）。 */
    @SuppressWarnings("unchecked")
    protected static int total(Object envelope) {
        Map<String, Object> data = data(envelope);
        return ((Number) data.get("total")).intValue();
    }

    /**
     * 解 zip：entry 名 → 文本内容。
     *
     * <p>脚本模式用例要看「打包后的 main.groovy 是用户脚本文本原样」——
     * 那要读 zip 内容，故这个辅助留在本类（打包的**产物形状**用例已拆到
     * {@link MockTxnPackageTests}，那边也有一份）。</p>
     */
    protected static Map<String, String> unzip(String base64) throws Exception {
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

    protected static int code(Object envelope) {
        return (Integer) ((Map<?, ?>) envelope).get("code");
    }

    /** 场景创建请求体（name + 缺省端口/机器 + 可选 projectId）。 */
    protected static Map<String, Object> instanceBody(String name, Object projectId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("httpPort", 11000);
        body.put("nodeId", 7);
        if (projectId != null) {
            body.put("projectId", projectId);
        }
        return body;
    }
}
