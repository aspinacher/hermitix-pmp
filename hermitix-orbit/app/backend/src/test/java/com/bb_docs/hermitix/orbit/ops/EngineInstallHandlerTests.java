package com.bb_docs.hermitix.orbit.ops;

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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **EngineInstall 声明式装机**（S-309 R4）：H2 全链——建声明 → 控制器生成编排并提交运行
 * （REMOTE 步骤 PENDING 等领取，集成里无人领取 → 停在 Installing）→ 幂等重入不重复建编排
 * → deployments 聚合按机器分组。装机终态（Installed）由 agent 回传驱动，见 42 册 §4.2。
 */
public class EngineInstallHandlerTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("run.updateStatus")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/modules/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("engine-install-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("ein.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/executor/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/ops/db/migration/V2__resource_model.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/modules/ops/db/migration/V4__action_template_full.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from ops_resource where kind in ('EngineInstall', 'Pipeline', 'ActionTemplate')");
        db.execute("delete from ops_node");
        db.execute("delete from ops_pipeline");
        db.execute("delete from ops_action");
    }

    @Test
    void createGeneratesPipelineRunAndEntersInstalling() {
        seedBuiltinActions();
        long nodeId = addRemoteNode("lab-1");

        Map<String, Object> out = data(create("jmeter", "5.6.3", "tok-1", "jmeter.zip", "lab-1", "/opt/engines"));

        assertEquals("Installing", out.get("phase"), "声明即调谐：生成编排并提交运行");
        Map<String, Object> status = (Map<String, Object>) out.get("status");
        assertTrue(((Number) status.get("runId")).longValue() > 0, "runId 已回写（审计缝）");

        // 编排真实生成：单步 REMOTE，动作=engine.deploy，目标机=声明里的 node
        List<Map<String, Object>> pipes = list(listPipelines());
        assertEquals(1, pipes.size(), "控制器生成了一条装机编排");
        assertTrue(String.valueOf(pipes.get(0).get("name")).startsWith("install-jmeter-5.6.3"));
    }

    @Test
    void reconcileIsIdempotentWhileRunPending() {
        seedBuiltinActions();
        addRemoteNode("lab-2");
        Map<String, Object> first = data(create("jmeter", "5.6.3", "tok-2", "jmeter.zip", "lab-2", "/opt/engines"));
        long id = ((Number) first.get("id")).longValue();

        Map<String, Object> again = data(reconcile(id));
        assertEquals("Installing", again.get("phase"), "仍在等 agent 领取：保持 Installing");
        List<Map<String, Object>> pipes = list(listPipelines());
        assertEquals(1, pipes.size(), "幂等重入：不重复建编排");
    }

    @Test
    void missingFieldsRejectedAndUnknownNodeFails() {
        seedBuiltinActions();
        assertEquals(1001, code(create("jmeter", null, "tok", "jmeter.zip", "lab-x", "/opt")));
        // 目标机不存在 → 控制器不抛，声明转 Failed（lastError 记原因）
        Map<String, Object> out = data(create("jmeter", "5.6.3", "tok-3", "jmeter.zip", "ghost", "/opt"));
        assertEquals("Failed", out.get("phase"));
    }

    @Test
    void deploymentsGroupsByNode() {
        seedBuiltinActions();
        addRemoteNode("lab-a");
        addRemoteNode("lab-b");
        create("jmeter", "5.6.3", "tok-a", "jmeter.zip", "lab-a", "/opt/engines");
        create("jmeter", "5.6.3", "tok-b", "jmeter.zip", "lab-b", "/opt/engines");

        List<Map<String, Object>> groups = list(deployments());
        assertEquals(2, groups.size(), "按目标机分组");
        Map<String, Object> groupA = findWhere(groups, g -> "lab-a".equals(g.get("node")));
        assertNotNull(groupA, "lab-a 组存在");
        List<Map<String, Object>> installs = (List<Map<String, Object>>) groupA.get("installs");
        assertEquals(1, installs.size());
        assertEquals("jmeter", installs.get(0).get("engineCode"));
    }

    @Test
    void deleteLaunchesUninstallAndRemovesRow() {
        seedBuiltinActions();
        addRemoteNode("lab-c");
        Map<String, Object> created = data(create("jmeter", "5.6.3", "tok-c", "jmeter.zip", "lab-c", "/opt/engines"));
        long id = ((Number) created.get("id")).longValue();

        Map<String, Object> out = data(call("DELETE", "/api/v1/engine-installs/" + id, "id", Long.valueOf(id), null));
        assertEquals(Boolean.TRUE, out.get("deleted"));
        assertNotNull(out.get("uninstallRunId"), "卸载编排已提交");
        assertEquals(null, db.one("select id from ops_resource where kind = 'EngineInstall' and id = ?", List.of(id)),
                "声明行已删");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static void seedBuiltinActions() {
        new OpsActionHandler().handle(ctx("GET", "/api/v1/ops/actions", null, null, null));
    }

    private static long addRemoteNode(String name) {
        // S-309 R5-3：目标机 = Machine 资源
        return db.insert("insert into ops_resource (kind, name, namespace, labels, annotations, spec, status,"
                + " generation, uid, creator, create_time, modify_time)"
                + " values ('Machine', ?, 'default', null, null,"
                + " ?, '{\"phase\":\"ONLINE\"}', 1, replace(uuid(), '-', ''), 'test', now(), now())",
                List.of(name,
                        "{\"deviceType\":\"执行机\",\"address\":\"127.0.0.1\"}"));
    }

    private static Object create(String engineCode, String version, String token,
                                 String packFilename, String targetNode, String baseDir) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("engineCode", engineCode);
        if (version != null) {
            body.put("version", version);
        }
        body.put("packToken", token);
        body.put("packFilename", packFilename);
        body.put("targetNode", targetNode);
        body.put("baseDir", baseDir);
        return call("POST", "/api/v1/engine-installs", null, null, body);
    }

    private static Object reconcile(long id) {
        return call("POST", "/api/v1/engine-installs/" + id + "/reconcile", "id", id, null);
    }

    private static Object listPipelines() {
        return new OpsPipelineHandler().handle(ctx("GET", "/api/v1/ops/pipelines", null, null, null));
    }

    private static Object deployments() {
        return call("GET", "/api/v1/engine-installs/deployments", null, null, null);
    }

    private static Object call(String method, String path, String varName, Long varValue,
                               Map<String, Object> body) {
        return new EngineInstallHandler().handle(ctx(method, path, varName, varValue, body));
    }

    private static ScriptContext ctx(String method, String path, String varName, Long varValue,
                                     Map<String, Object> body) {
        ScriptContext context = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.path = path;
        LinkedHashMap<String, String> vars = new LinkedHashMap<>();
        if (varName != null && varValue != null) {
            vars.put(varName, String.valueOf(varValue));
        }
        request.pathVars = vars;
        request.body = body == null ? new LinkedHashMap<>() : new LinkedHashMap<>(body);
        context.request = request;
        context.user = Map.of("username", "tester", "roles", List.of("ADMIN"));
        return context;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> env(Object raw) {
        return (Map<String, Object>) raw;
    }

    private static int code(Object raw) {
        Object code = env(raw).get("code");
        return code == null ? 0 : ((Number) code).intValue();
    }

    private static Map<String, Object> data(Object raw) {
        return (Map<String, Object>) env(raw).get("data");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object raw) {
        return (List<Map<String, Object>>) env(raw).get("data");
    }

    private static Map<String, Object> findWhere(List<Map<String, Object>> rows,
                                                 java.util.function.Predicate<Map<String, Object>> match) {
        for (Map<String, Object> row : rows) {
            if (match.test(row)) {
                return row;
            }
        }
        return null;
    }
}
