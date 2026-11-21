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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 执行机通道（{@link OpsAgentHandler}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉**身份解析 + 回传收敛**这条闭环（认领的 CAS 乐观锁已由 {@code OpsClaimTests} 覆盖，此处不重复）：
 * 身份按**节点名**认（`executor_node` 与 `ops_node` 两套 id 不同空间，靠名字搭桥；认不到才回落 nodeId）、
 * 无活可领回 {@code claimed:false} 而非报错、回传把步骤写结果并按同口径**重新收敛整次运行**
 * （回传可能正好是最后一步——不重算 run 会永远停在 RUNNING）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class OpsAgentHandlerTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("run.select")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/plugins/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("ops-agent-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("agent.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        // S-309 R5-3：V2 的 Machine 迁移段引用 executor_node——先落 executor V1，再落资源模型 V2
        database.runScript(Files.readString(
                Path.of("app/plugins/executor/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V2__resource_model.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V2__resource_model.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from ops_run");
        db.execute("delete from ops_node");
    }

    // ── 身份 / 认领 ─────────────────────────────────────────────────────

    @Test
    void claimWithoutIdentityRejected() {
        assertEquals(1001, code(claim(Map.of())), "既无 nodeName 也无 nodeId");
        assertEquals(1001, code(claim(Map.of("nodeName", "查无此机"))), "名字认不到、又无 nodeId → 1001");
    }

    @Test
    void claimWithoutWorkReturnsClaimedFalseAndBeats() {
        long nodeId = addNode("闲置机");

        Map<String, Object> out = data(claim(Map.of("nodeName", "闲置机")));
        assertEquals(Boolean.FALSE, out.get("claimed"), "没活干回 claimed:false（不报错，免得日志被噪声填满）");
        assertEquals("ONLINE", OpsSupport.parseResourceJson(
                db.one("select status from ops_resource where id = ?", List.of(nodeId)).get("status")).get("phase"),
                "领不到活也说明 agent 活着 → 心跳推进为 ONLINE");
    }

    // ── 认领 → 回传 闭环 ────────────────────────────────────────────────

    @Test
    void claimByNodeNameThenResultConvergesRunToSuccess() {
        long nodeId = addNode("执行机一");
        long runId = addRunningRun("冒烟", stepsJson(nodeId, "PENDING", "echo hi"));

        Map<String, Object> claimed = data(claim(Map.of("nodeName", "执行机一")));
        assertEquals(Boolean.TRUE, claimed.get("claimed"));
        assertEquals(runId, ((Number) claimed.get("runId")).longValue(), "认出来的 runId");
        assertEquals("echo hi", claimed.get("command"), "命令一并下发");
        assertEquals("RUNNING", claimed.get("status"), "被占住的那步状态推进为 RUNNING");
        assertTrue(String.valueOf(runRow(runId).get("results"))
                .contains("RUNNING"), "占位已落库（读改写回写）");

        Map<String, Object> done = data(result(Map.of("runId", runId, "seq", 1, "exitCode", 0, "output", "hi")));
        assertEquals(Boolean.TRUE, done.get("saved"));
        assertEquals("SUCCESS", done.get("status"), "最后一步回传后整次运行收敛为 SUCCESS");

        Map<String, Object> run = runRow(runId);
        assertEquals("SUCCESS", run.get("status"), "run 不再停在 RUNNING");
        assertTrue(String.valueOf(run.get("results")).contains("\"status\":\"SUCCESS\""));
    }

    @Test
    void resultWithNonZeroExitFailsRun() {
        long nodeId = addNode("执行机二");
        long runId = addRunningRun("冒烟", stepsJson(nodeId, "RUNNING", "false"));

        Map<String, Object> done = data(result(Map.of("runId", runId, "seq", 1, "exitCode", 1, "output", "boom")));
        assertEquals("FAILED", done.get("status"));
        assertEquals("FAILED", runRow(runId).get("status"));
    }

    @Test
    void resultValidatesRunAndSeq() {
        assertEquals(1004, code(result(Map.of("runId", 999999, "seq", 1, "exitCode", 0))), "运行记录不存在");

        long nodeId = addNode("执行机三");
        long runId = addRunningRun("冒烟", stepsJson(nodeId, "RUNNING", "echo"));
        assertEquals(1001, code(result(Map.of("runId", runId, "seq", 5, "exitCode", 0))),
                "seq 越界（业务序号 1 起、steps 0 起，混用即越界）");
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static long addNode(String name) {
        // S-309 R5-3：agent 心跳/身份桥切 Machine 资源——夹具改插 ops_resource kind=Machine
        return db.insert("insert into ops_resource (kind, name, namespace, labels, annotations, spec, status,"
                + " generation, uid, creator, create_time, modify_time)"
                + " values ('Machine', ?, 'default', null, null,"
                + " ?, '{\"phase\":\"ONLINE\"}', 1, replace(uuid(), '-', ''), 'test', now(), now())",
                List.of(name,
                        "{\"address\":\"127.0.0.1\",\"deviceType\":\"执行机\"}"));
    }

    private static long addRunningRun(String pipelineName, String steps) {
        // S-309 R3-3：Run 资源——spec{pipelineId:1, pipelineName}，status{phase:RUNNING, results, ...}
        return db.insert("insert into ops_resource (kind, name, namespace, labels, spec, status,"
                + " generation, uid, creator, create_time, modify_time)"
                + " values ('Run', concat('run-', replace(uuid(), '-', '')), 'default', null,"
                + " json_object('pipelineId', 1, 'pipelineName', ?),"
                + " json_object('phase', 'RUNNING', 'results', ?, 'passed', 0, 'failed', 0,"
                + " 'triggerBy', 'alice', 'startTime', '2026-11-05'),"
                + " 1, replace(uuid(), '-', ''), 'test', now(6), now(6))",
                List.of(pipelineName, steps));
    }

    /** 读一条 Run 资源并拍平（旧 ops_run 行形状）。 */
    private static Map<String, Object> runRow(long runId) {
        return OpsSupport.flattenRun(db.one("select id, name, labels, spec, status from ops_resource"
                + " where kind = 'Run' and id = ?", List.of(runId)));
    }

    private static String stepsJson(long nodeId, String status, String command) {
        return "[{\"seq\":1,\"status\":\"" + status + "\",\"nodeId\":" + nodeId
                + ",\"command\":\"" + command + "\",\"actionName\":\"a\"}]";
    }

    private static Object claim(Map<String, Object> body) {
        return call("/api/v1/ops/agent/claim", body);
    }

    private static Object result(Map<String, Object> body) {
        return call("/api/v1/ops/agent/result", body);
    }

    private static Object call(String path, Map<String, Object> body) {
        ScriptContext context = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.path = path;
        request.pathVars = new LinkedHashMap<>();
        request.body = new LinkedHashMap<>(body);
        context.request = request;
        return new OpsAgentHandler().handle(context);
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
