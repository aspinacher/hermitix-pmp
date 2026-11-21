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
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 设备（{@code ops_node}）的**在用反查与删除保护**（S-234 P6 设备侧）：
 * 池成员关系（本域）与挡板实例部署目标（跨域按 key 读）任一在用即拒删 1005，
 * 明细经 {@code GET /ops/nodes/{id}/usages} 摆出来；解绑后可删。
 *
 * <p>**perf 侧不在保护面**：{@code perf_execution.node_id} 是执行期快照，
 * schema 注释明写「节点本身可能后被删」——历史记录有意允许悬空（自证「谁跑的」），
 * 拿它拦删除会让设备永远删不掉（见 {@code OpsNodeUsage} 类注释）。</p>
 *
 * <p>用**真 SQLite + 真处理器 + 真 SQL 目录**跑（与其它插件单测同法）。</p>
 *
 * @author aspinacher
 * @since 2026-11-12
 */
class OpsNodeUsageTests {

    private static Database database;
    private static DataAccess db;
    private final OpsNodeHandler handler = new OpsNodeHandler();

    @BeforeAll
    static void openDatabase() throws Exception {
        // **按源分别守卫**（各查一个代表 key）：合起来守卫会在「另一测试类已 load 过 ops、
        // 但 mock 的代表 key 不在」时重 load ops → SqlCatalog 撞「key 重复」（OpsPoolP5Tests
        // 2026-11-12 全量实测的顺序依赖错，同款教训直接照抄）。
        if (!SqlCatalog.keys().contains("node.list")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/modules/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        if (!SqlCatalog.keys().contains("mock.instance.list")) {
            SqlCatalog.loadText("mock", Files.readString(
                    Path.of("app/modules/mock/sql/mock.sql"), StandardCharsets.UTF_8));
        }
        // 两个代表 key 必须真装上（守卫 key 因 SQL 改名漂移而失效时这里立刻红，不拖到调用才炸）
        assertTrue(SqlCatalog.keys().contains("node.usage.byPool"),
                "ops SQL 目录应含 node.usage.byPool");
        assertTrue(SqlCatalog.keys().contains("mock.instance.usagesByNode"),
                "mock SQL 目录应含 mock.instance.usagesByNode");
        Path root = TestTemp.dir("ops-node-usage-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("node-usage.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        database.runScript(Files.readString(
                Path.of("app/modules/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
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
        db.execute("delete from ops_pool_node");
        db.execute("delete from ops_pool");
        db.execute("delete from ops_node");
        db.execute("delete from mock_instance");
    }

    private ScriptContext context(String method, Map<String, String> pathVars, Map<String, Object> body) {
        ScriptContext ctx = new ScriptContext(db);
        ServerRequest request = new ServerRequest();
        request.method = method;
        request.pathVars = pathVars == null ? new LinkedHashMap<>() : pathVars;
        request.body = body == null ? new LinkedHashMap<>() : body;
        ctx.request = request;
        return ctx;
    }

    private static Map<String, String> idPath(long id) {
        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("id", String.valueOf(id));
        return pathVars;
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

    private long createDevice(String name) {
        return ((Number) data(handler.handle(context("POST", null, Map.of("name", name)))).get("id")).longValue();
    }

    private long createPoolOwning(String name, long nodeId) {
        return ((Number) data(new OpsPoolHandler().handle(context("POST", null,
                Map.of("name", name, "nodeIds", List.of(nodeId))))).get("id")).longValue();
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> usagesOf(long nodeId) {
        ScriptContext uctx = context("GET", idPath(nodeId), null);
        uctx.request.path = "/api/v1/ops/nodes/" + nodeId + "/usages";
        return rows(handler.handle(uctx));
    }

    // ── 池成员在用 ─────────────────────────────────────────────────────

    @Test
    void deleteBlockedByPoolMembershipAndUsagesListed() {
        long node = createDevice("被池引用的机器");
        createPoolOwning("引用它的池", node);
        assertEquals(1005, code(handler.handle(context("DELETE", idPath(node), null))), "池成员在用即拒删");
        List<Map<String, Object>> usages = usagesOf(node);
        assertEquals(1, usages.size(), "明细一条：池成员");
        assertEquals("POOL_MEMBER", usages.get(0).get("kind"));
        assertEquals("引用它的池", usages.get(0).get("name"), "明细给出池名（该去解绑哪一个）");
        // 解绑（移出池）后可删
        db.execute("delete from ops_pool_node where node_id = ?", Arrays.asList(node));
        assertEquals(Boolean.TRUE, data(handler.handle(context("DELETE", idPath(node), null))).get("deleted"), "解绑后可删");
    }

    @Test
    void deleteBlockedByMockInstanceTargetAndMessageNamesIt() {
        long node = createDevice("挡板目标机");
        db.insert("insert into mock_instance (name, node_id) values (?, ?)", Arrays.asList("挡板A", node));
        assertEquals(1005, code(handler.handle(context("DELETE", idPath(node), null))), "挡板实例在用即拒删");
        List<Map<String, Object>> usages = usagesOf(node);
        assertEquals("MOCK_INSTANCE", usages.get(0).get("kind"));
        assertEquals("挡板A", usages.get(0).get("name"));
        // 拒绝消息要点名引用方（summary），不能只说「有 N 个在用」
        Object refused = handler.handle(context("DELETE", idPath(node), null));
        assertTrue(String.valueOf(((Map<?, ?>) refused).get("message")).contains("挡板实例"),
                "拒绝消息点名「挡板实例」");
    }

    @Test
    void softDeletedPoolMembershipDoesNotBlock() {
        long node = createDevice("孤儿成员关系");
        // 手工造「软删池 + 成员关系还在」的孤儿态：真流程软删池会一并清成员（pool.memberClear），
        // 这条钉的是 SQL 的防御过滤（is_deleted = 0）——孤儿行不得把设备锁死。
        db.insert("insert into ops_pool (name, is_deleted) values (?, 1)", Arrays.asList("已软删的池"));
        long poolId = ((Number) db.one("select id from ops_pool where name = ?",
                Arrays.asList("已软删的池")).get("id")).longValue();
        db.insert("insert into ops_pool_node (pool_id, node_id) values (?, ?)", Arrays.asList(poolId, node));
        assertEquals(Boolean.TRUE, data(handler.handle(context("DELETE", idPath(node), null))).get("deleted"),
                "软删池的孤儿成员关系不拦删设备");
    }

    // ── 无引用可删 + 存在性 ───────────────────────────────────────────

    @Test
    void deleteSucceedsWhenNothingReferences() {
        long node = createDevice("无引用机器");
        assertEquals(Boolean.TRUE, data(handler.handle(context("DELETE", idPath(node), null))).get("deleted"));
        assertEquals(1004, code(handler.handle(context("DELETE", idPath(node), null))),
                "再删一次：不存在即 1004（此前删不存在的 id 也回 deleted:true，S-205 同族已补）");
    }

    @Test
    void usagesOfMissingDeviceReportsNotFound() {
        ScriptContext uctx = context("GET", idPath(99999), null);
        uctx.request.path = "/api/v1/ops/nodes/99999/usages";
        assertEquals(1004, code(handler.handle(uctx)), "明细口也要先验存在");
    }
}
