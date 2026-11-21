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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 编排（{@link OpsPipelineHandler}）：真 SQLite + 真 SQL 目录，直调 handler。
 *
 * <p>钉 CRUD 与三条执行守卫：空名 1001、重名 1005、改不存在 1004（与新建同口径，S-205）；
 * 执行侧**不引真 shell**——只走「不存在 1004 / 无步骤 1001 / 步骤缺目标 → FAILED 并落 run」这三条
 * 到不了目标机的分支，避免在单测里跑真命令。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class OpsPipelineHandlerTests {

    private static final String BASE = "/api/v1/ops/pipelines";

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("pipeline.list")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/plugins/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("ops-pipeline-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("pipeline.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/executor/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V2__resource_model.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V4__action_template_full.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        db.execute("delete from ops_resource where kind in ('Run', 'Pipeline', 'ActionTemplate')");
    }

    // ── CRUD ────────────────────────────────────────────────────────────

    @Test
    void listCarriesStepsAndDetailRejectsMissing() {
        long id = create(Map.of("name", "冒烟", "description", "起停一次",
                "steps", List.of(Map.of("seq", 1, "actionName", "挡板部署"))));

        List<Map<String, Object>> rows = list(listAll());
        assertEquals(1, rows.size());
        Map<String, Object> row = rows.get(0);
        assertEquals("冒烟", row.get("name"));
        assertTrue(String.valueOf(row.get("steps")).contains("挡板部署"),
                "列表就带 steps（否则编辑拿列表行开弹窗一存就把步骤删了）");

        assertEquals("起停一次", data(callType("GET", id)).get("description"));
        assertEquals(1004, code(callType("GET", 999999L)));
    }

    @Test
    void createValidatesNameAndRejectsDuplicate() {
        assertEquals(1001, code(save("POST", null, Map.of("name", "  "))), "空名");

        create(Map.of("name", "甲"));
        assertEquals(1005, code(save("POST", null, Map.of("name", "甲"))), "同名已存在");
    }

    @Test
    void updateAppliesAndRejectsMissingAndDuplicate() {
        long a = create(Map.of("name", "甲", "steps", List.of()));
        long b = create(Map.of("name", "乙"));

        assertEquals(1004, code(save("PUT", 999999L, Map.of("name", "x"))),
                "改不存在 → 1004（不是静默 saved）");
        assertEquals(1005, code(save("PUT", b, Map.of("name", "甲"))), "改名撞已有名 → 1005");
        assertEquals(1001, code(call("PUT", BASE, null, null, Map.of("name", "x"))), "无 id → 1001");

        assertTrue(data(save("PUT", a, Map.of("name", "甲改", "description", "改了"))).containsKey("id"));
        Map<String, Object> row = data(callType("GET", a));
        assertEquals("甲改", row.get("name"));
        assertEquals("改了", row.get("description"));
    }

    @Test
    void deleteRemovesPipelineIdempotently() {
        long id = create(Map.of("name", "待删"));

        assertEquals(Boolean.TRUE, data(callType("DELETE", id)).get("deleted"));
        assertNull(db.one("select id from ops_pipeline where id = ?", List.of(id)));
        assertEquals(Boolean.TRUE, data(callType("DELETE", 999999L)).get("deleted"));
        assertEquals(1001, code(call("DELETE", BASE, null, null, null)), "无 id → 1001");
    }

    // ── 执行（不引真 shell 的三条分支） ─────────────────────────────────

    @Test
    void runRejectsMissingPipelineAndEmptySteps() {
        assertEquals(1004, code(run(999999L)), "编排不存在 → 1004");

        long empty = create(Map.of("name", "空的"));
        assertEquals(1001, code(run(empty)), "没有步骤 → 1001（别落一条空 run）");
    }

    @Test
    void runRecordsFailedStepAndFinishesFailed() {
        long id = create(Map.of("name", "缺目标",
                "steps", List.of(Map.of("seq", 1, "actionName", "挡板部署", "command", "echo hi"))));

        Map<String, Object> out = data(run(id));
        assertEquals("FAILED", out.get("status"));
        assertEquals(1, ((Number) out.get("failed")).intValue());
        assertEquals(0, ((Number) out.get("passed")).intValue());
        assertEquals(0, ((Number) out.get("unfinished")).intValue(), "没有 PENDING，不是未完成");

        Map<String, Object> runRow = db.one(
                "select id, name, labels, spec, status from ops_resource"
                        + " where kind = 'Run' order by id desc limit 1");
        Map<String, Object> run = OpsSupport.flattenRun(runRow);
        assertEquals("FAILED", run.get("status"), "run 落库");
        assertTrue(String.valueOf(run.get("results")).contains("未选择目标机器"),
                "步骤失败原因内联在 results 里：" + run.get("results"));
    }
    @Test
    void unsupportedMethodRejected() {
        assertEquals(405, code(call("PATCH", BASE, null, null, null)));
    }

    // ── 夹具 ────────────────────────────────────────────────────────────

    private static Object save(String method, Long id, Map<String, Object> body) {
        return call(method, id == null ? BASE : BASE + "/" + id, id == null ? null : "id", id, body);
    }

    private static long create(Map<String, Object> body) {
        Object raw = save("POST", null, body);
        Map<String, Object> out = data(raw);
        if (out == null || !out.containsKey("id")) {
            throw new AssertionError("创建应成功，实际信封：" + raw);
        }
        return ((Number) out.get("id")).longValue();
    }

    /** POST /pipelines/{id}/run —— 路径含 `/run` 即走执行分支。 */
    private static Object run(long id) {
        return call("POST", BASE + "/" + id + "/run", "id", id, null);
    }

    private static Object callType(String method, long id) {
        return call(method, BASE + "/" + id, "id", id, null);
    }

    private static Object listAll() {
        return call("GET", BASE, null, null, null);
    }

    private static Object call(String method, String path, String varName, Object varValue,
                               Map<String, Object> body) {
        ScriptContext context = new ScriptContext(db);
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("username", "alice");
        context.user = user;
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.path = path;
        request.pathVars = new LinkedHashMap<>();
        if (varName != null) {
            request.pathVars.put(varName, String.valueOf(varValue));
        }
        if (body != null) {
            request.body = new LinkedHashMap<>(body);
        }
        context.request = request;
        return new OpsPipelineHandler().handle(context);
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

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object raw) {
        return (List<Map<String, Object>>) env(raw).get("data");
    }
}
