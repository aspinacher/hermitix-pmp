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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 运维**运行记录**（{@link OpsRunHandler}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>三条路由靠**路径**分流（`/pipelines/` 走历史，否则按方法走详情 / 删除），故用例按路径形态各钉一条：
 * 单次运行明细（含不存在 1004）、按编排归集的历史（**倒序**、不串别的编排）、以及删除
 * （ops_run 没有列表接口，删编排后留下的无主 run 就靠它清——否则自增 id 复用会把旧 run 带出来）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class OpsRunHandlerTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("run.select")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/plugins/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("ops-run-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("opsrun.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/executor/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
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
        db.execute("delete from ops_resource where kind = 'Run'");
    }

    private static long addRun(long pipelineId, String name, String status) {
        // S-309 R3-3：Run 资源——spec{pipelineId,pipelineName}，status{phase,results,passed,failed,...}
        return db.insert("insert into ops_resource (kind, name, namespace, labels, spec, status,"
                + " generation, uid, creator, create_time, modify_time)"
                + " values ('Run', concat('run-', replace(uuid(), '-', '')), 'default', null,"
                + " json_object('pipelineId', ?, 'pipelineName', ?),"
                + " json_object('phase', ?, 'results', '[]', 'passed', 0, 'failed', 0,"
                + " 'triggerBy', 'alice', 'startTime', '2026-11-05'),"
                + " 1, replace(uuid(), '-', ''), 'test', now(6), now(6))",
                List.of(pipelineId, name, status));
    }

    private static Object call(String method, String path, String varName, long varValue) {
        ScriptContext context = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.path = path;
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put(varName, String.valueOf(varValue));
        request.pathVars = vars;
        context.request = request;
        return new OpsRunHandler().handle(context);
    }

    @Test
    void detailReturnsRunAndRejectsMissing() {
        long id = addRun(1L, "冒烟", "SUCCESS");

        Map<String, Object> run = data(call("GET", "/api/v1/ops/runs/" + id, "runId", id));
        assertEquals(1L, ((Number) run.get("pipelineId")).longValue());
        assertEquals("冒烟", run.get("pipelineName"));
        assertEquals("SUCCESS", run.get("status"));
        assertEquals("[]", run.get("results"), "步骤结果内联在 results 里");

        assertEquals(1004, code(call("GET", "/api/v1/ops/runs/999999", "runId", 999999L)));
    }

    @Test
    void historyListsOnlyThisPipelineNewestFirst() {
        long first = addRun(1L, "第一次", "SUCCESS");
        long second = addRun(1L, "第二次", "FAILED");
        addRun(2L, "别家编排", "SUCCESS");

        List<Map<String, Object>> rows = list(call("GET", "/api/v1/ops/pipelines/1/runs", "id", 1L));
        assertEquals(2, rows.size(), "只回本编排的运行");
        assertEquals(second, ((Number) rows.get(0).get("id")).longValue(), "最近的排前面");
        assertEquals(first, ((Number) rows.get(1).get("id")).longValue());
        assertTrue(rows.stream().allMatch(row -> ((Number) row.get("pipelineId")).longValue() == 1L));
    }

    @Test
    void removeDeletesRunRecord() {
        long id = addRun(3L, "待清", "SUCCESS");

        assertEquals(Boolean.TRUE, data(call("DELETE", "/api/v1/ops/runs/" + id, "runId", id)).get("deleted"));
        assertNull(db.one("select id from ops_resource where kind = 'Run' and id = ?", List.of(id)), "记录应删掉");
        // 删不存在的也回成功（幂等清理）
        assertEquals(Boolean.TRUE, data(call("DELETE", "/api/v1/ops/runs/999999", "runId", 999999L)).get("deleted"));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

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

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object raw) {
        return (List<Map<String, Object>>) env(raw).get("data");
    }
}
