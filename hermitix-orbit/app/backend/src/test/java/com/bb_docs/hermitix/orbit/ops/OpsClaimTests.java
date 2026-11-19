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
 * 执行机**认领的乐观锁**（S-35）。
 *
 * <p>缺陷：`claim` 是「读结果列 → 改内存 → 整列覆盖」，**无 CAS**；两个 agent 同刻读到同一步会**重复执行**
 * （两边都改成功、后写的盖掉先写的）。修法：带**旧值 CAS** 回写（`update … where id=? and results=?`）——
 * 只有 results 仍是读到的那份时才占位成功。</p>
 *
 * <p>这里钉两件事：① **SQL 层**——同一份旧值只能 CAS 成功一次（用同一 oldRaw 再改即 0 行）；② **行为层**——
 * 第一步被领走后，第二次认领拿不到（claimed=false）。用**真 SQLite + 真处理器 + 真 SQL 目录**跑。</p>
 *
 * @author aspinacher
 * @since 2026-10-27
 */
class OpsClaimTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("run.claimStep")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/plugins/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("ops-claim-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("ops.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void freshScope() {
        db.execute("delete from ops_run");
        db.execute("delete from ops_node");
    }

    private ScriptContext claimContext(long nodeId) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.path = "/api/v1/ops/agent/claim";
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("nodeId", nodeId);
        request.body = body;
        ctx.request = request;
        return ctx;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> data(Object envelope) {
        return (Map<String, Object>) ((Map<String, Object>) envelope).get("data");
    }

    /**
     * 建一台 ONLINE 的**执行机**（远程设备），返回其 id。
     *
     * <p>S-189 起 {@code kind} 列已废除，改 {@code device_type}（指 {@code ops_device_type.name}）——
     * 类型表要先种，否则 {@code node.list} 联表取不到 {@code access}、执行链按「判不出＝远程」兜底。</p>
     */
    private long node(String name) throws Exception {
        // 幂等：本 helper 会被多次调用，名字唯一键不容重复插入
        db.execute("insert ignore into ops_device_type (name, domain, access, param_schema, builtin, "
                + "description, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?, ?)",
                List.of("执行机", "PERF", "AGENT", "{}", 1, "测试用", "", ""));
        return db.insert("insert into ops_node (name, device_type, status, create_time, update_time) "
                + "values (?, '执行机', 'ONLINE', '', '')", List.of(name));
    }

    /** 建一次 RUNNING 运行，其第 1 步为「派给 nodeId 的 PENDING 远程步骤」。 */
    private long runWithPendingStep(long nodeId) throws Exception {
        String results = "[{\"seq\":1,\"nodeId\":" + nodeId
                + ",\"actionName\":\"echo\",\"targetName\":\"n\",\"status\":\"PENDING\"}]";
        return db.insert("insert into ops_run (pipeline_id, pipeline_name, status, results, start_time) "
                + "values (1, 'p', 'RUNNING', ?, '')", List.of(results));
    }

    @Test
    void staleWriteIsRejectedByCas() throws Exception {
        long n = node("srv-1");
        long runId = runWithPendingStep(n);
        String oldRaw = String.valueOf(db.one("select results from ops_run where id = ?", List.of(runId))
                .get("results"));
        String newRaw = oldRaw.replace("PENDING", "RUNNING");

        // 第一份（仍是 oldRaw）→ 占位成功
        assertEquals(1, db.execute(SqlCatalog.sql("run.claimStep"), List.of(newRaw, runId, oldRaw)),
                "CAS 应恰好成功一次");
        // 拿同一份**旧值**再改 → 已是 newRaw，旧值不再匹配 → 0 行（正是「两个 agent 同刻只一个能成功」）
        assertEquals(0, db.execute(SqlCatalog.sql("run.claimStep"), List.of(newRaw, runId, oldRaw)),
                "陈旧旧值的 CAS 必须被拒");
    }

    @Test
    void secondClaimGetsNothingAfterFirstTakesIt() throws Exception {
        long n = node("srv-1");
        runWithPendingStep(n);

        Map<String, Object> first = data(new OpsAgentHandler().handle(claimContext(n)));
        assertEquals(Boolean.TRUE, first.get("claimed"), "第一次应领到");

        Map<String, Object> second = data(new OpsAgentHandler().handle(claimContext(n)));
        assertEquals(Boolean.FALSE, second.get("claimed"), "第二步已被领走，第二次应领不到");
    }

    @Test
    void claimIgnoresStepsForOtherNodes() throws Exception {
        long a = node("srv-a");
        long b = node("srv-b");
        runWithPendingStep(a); // 步骤派给 srv-a

        Map<String, Object> byB = data(new OpsAgentHandler().handle(claimContext(b)));
        assertEquals(Boolean.FALSE, byB.get("claimed"), "srv-b 不该领到派给 srv-a 的步骤");

        Map<String, Object> byA = data(new OpsAgentHandler().handle(claimContext(a)));
        assertTrue(Boolean.TRUE.equals(byA.get("claimed")), "srv-a 应领到自己的步骤");
    }
}
