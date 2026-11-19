package com.bb_docs.hermitix.orbit.executor;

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

/**
 * 节点状态切换（{@link NodeStatuses}）：OFFLINE 语义＝回收全部持有——
 * 计数同步归零（S-305：曾只改 status，离线回收不经 report 的 -1，
 * 每轮离线泄漏 1 槽，攒满即「并发已满」幽灵槽位）；ONLINE/MAINTENANCE 不动计数。
 *
 * @author aspinacher
 * @since 2026-11-17
 */
class NodeStatusesTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        if (!SqlCatalog.keys().contains("executor.nodeStatuses.updateOffline")) {
            SqlCatalog.loadText("executor", Files.readString(
                    Path.of("app/plugins/executor/sql/executor.sql"), StandardCharsets.UTF_8));
        }
        Path root = TestTemp.dir("node-statuses-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("ns.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/plugins/executor/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void fresh() {
        db.execute("delete from executor_node", List.of());
    }

    private static long seed(String name, int runningTasks) {
        db.execute(
                "insert into executor_node(name, address, status, running_tasks, concurrency, last_heartbeat)"
                        + " values(?, 'smoke', 'ONLINE', ?, 4, now())",
                List.of(name, runningTasks));
        return ((Number) db.one("select id from executor_node where name = ?", List.of(name)).get("id")).longValue();
    }

    private static Map<String, Object> call(String status, long nodeId) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = "POST";
        request.path = "/api/v1/nodes/" + nodeId + "/" + status.toLowerCase();
        request.pathVars = new LinkedHashMap<>();
        request.pathVars.put("nodeId", String.valueOf(nodeId));
        request.body = new LinkedHashMap<>();
        ctx.request = request;
        return (Map<String, Object>) NodeStatuses.set(ctx, status);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> nodeRow(long id) {
        return db.one("select status, running_tasks from executor_node where id = ?", List.of(id));
    }

    @Test
    void 下线归零计数() {
        long id = seed("n-off", 3);

        call("OFFLINE", id);

        Map<String, Object> row = nodeRow(id);
        assertEquals("OFFLINE", row.get("status"));
        assertEquals(0, ((Number) row.get("running_tasks")).intValue(), "S-305：离线回收须同步归零计数");
    }

    @Test
    void 上线与维护不动计数() {
        long id = seed("n-keep", 2);

        call("MAINTENANCE", id);
        assertEquals(2, ((Number) nodeRow(id).get("running_tasks")).intValue(), "MAINTENANCE 下在途作业继续跑，计数保持");
        call("ONLINE", id);
        assertEquals(2, ((Number) nodeRow(id).get("running_tasks")).intValue(), "纯状态切换（非 register）不归零计数——归零属 register 语义");
    }

    @Test
    void 节点不存在回1004() {
        Map<String, Object> env = call("OFFLINE", 999999);
        assertEquals(1004, ((Number) env.get("code")).intValue());
    }
}
