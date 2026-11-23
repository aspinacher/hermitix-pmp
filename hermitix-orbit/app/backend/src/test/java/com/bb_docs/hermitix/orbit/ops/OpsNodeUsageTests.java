package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「谁在用这台设备」的在用反查（S-234 P6 设备侧）：池成员关系（ops_pool_node，本域）
 * + 挡板实例的部署目标（mock_instance.node_id，跨域），照 {@link OpsPoolP5Tests} 的
 * 真数据库 + 真 SQL 目录口径逐分支钉住。
 *
 * <p><b>S-319（修前必红）</b>：本类首查询引用的 {@code node.usage.byPool} 从未登记进
 * ops SQL 目录（同 S-315 的「handler 引用而 catalog 缺席」形态）——设备侧引用保护一调即抛
 * {@code IllegalStateException: SQL 未登记}。测试先红（登记断言 + usages 调用当场炸），
 * 一行 SQL 修复（ops.sql 补登记）后钉住回归：池成员 + 挡板实例两类引用一次列全、
 * mock 插件缺席时按容错口径跳过不抛、软删池不计入在用。</p>
 *
 * @author aspinacher
 * @since 2026-11-23
 */
class OpsNodeUsageTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        // 目录按源守卫装载（同 OpsPoolP5Tests：合起来守卫会踩「别类已 load 过另一源」的顺序坑）
        if (!SqlCatalog.keys().contains("pool.list")) {
            SqlCatalog.loadText("ops", Files.readString(
                    Path.of("app/modules/ops/sql/ops.sql"), StandardCharsets.UTF_8));
        }
        if (!SqlCatalog.keys().contains("mock.instance.list")) {
            SqlCatalog.loadText("mock", Files.readString(
                    Path.of("app/modules/mock/sql/mock.sql"), StandardCharsets.UTF_8));
        }
        assertTrue(SqlCatalog.keys().contains("node.usage.byPool"),
                "S-319：OpsNodeUsage 引用的 node.usage.byPool 必须登记进 ops SQL 目录");
        assertTrue(SqlCatalog.keys().contains("mock.instance.usagesByNode"),
                "mock SQL 目录应已载入（设备侧反查 key mock.instance.usagesByNode）");
        Path root = TestTemp.dir("ops-node-usage-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("ops-node-usage.db").toString().replace('\\', '/')
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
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
        db.execute("delete from mock_instance");
    }

    private static ScriptContext context() {
        return new ScriptContext(db);
    }

    /** 每用例一个独立设备号，避免同库用例间串扰。 */
    private static long nextNodeId() {
        return System.nanoTime() % 1_000_000_000L + 1;
    }

    @Test
    void usagesCombinesPoolMembershipAndMockTargets() {
        long nodeId = nextNodeId();
        long poolId = db.insert("insert into ops_pool (name) values (?)", Arrays.asList("部署池-甲"));
        db.execute("insert into ops_pool_node (pool_id, node_id) values (?, ?)",
                Arrays.asList(poolId, nodeId));
        db.insert("insert into mock_instance (name, node_id) values (?, ?)",
                Arrays.asList("订单挡板", nodeId));

        List<Map<String, Object>> usages = OpsNodeUsage.usages(context(), nodeId);
        assertEquals(2, usages.size(), "池成员 + 挡板实例两类引用一次列全");
        long pools = usages.stream().filter(u -> "POOL_MEMBER".equals(u.get("kind"))).count();
        long instances = usages.stream().filter(u -> "MOCK_INSTANCE".equals(u.get("kind"))).count();
        assertEquals(1, pools);
        assertEquals(1, instances);
        assertTrue(usages.stream().anyMatch(u -> "部署池-甲".equals(u.get("name"))), "池名进明细");
        assertTrue(usages.stream().anyMatch(u -> "订单挡板".equals(u.get("name"))), "实例名进明细");
        assertEquals("池成员 1 处、挡板实例 1 个", OpsNodeUsage.summary(usages));
    }

    @Test
    void softDeletedPoolDoesNotCountAsUsage() {
        long nodeId = nextNodeId();
        long poolId = db.insert("insert into ops_pool (name) values (?)", Arrays.asList("已删池"));
        db.execute("insert into ops_pool_node (pool_id, node_id) values (?, ?)",
                Arrays.asList(poolId, nodeId));
        db.insert("insert into mock_instance (name, node_id) values (?, ?)",
                Arrays.asList("活实例", nodeId));
        db.execute("update ops_pool set is_deleted = 1 where id = ?", Arrays.asList(poolId));

        List<Map<String, Object>> usages = OpsNodeUsage.usages(context(), nodeId);
        assertEquals(1, usages.size(), "软删池不计入在用（成员行随删池清掉，这里双保险）");
        assertEquals("MOCK_INSTANCE", usages.get(0).get("kind"));
    }

    @Test
    void mockOnlyNodeListsInstancesWithoutPool() {
        long nodeId = nextNodeId();
        db.insert("insert into mock_instance (name, node_id) values (?, ?)",
                Arrays.asList("裸部署实例", nodeId));
        List<Map<String, Object>> usages = OpsNodeUsage.usages(context(), nodeId);
        assertEquals(1, usages.size());
        assertEquals("MOCK_INSTANCE", usages.get(0).get("kind"));
        assertEquals("裸部署实例", usages.get(0).get("name"));
    }

    @Test
    void unreferencedNodeReportsEmpty() {
        assertTrue(OpsNodeUsage.usages(context(), nextNodeId()).isEmpty(), "无任何引用回空");
        assertEquals("", OpsNodeUsage.summary(List.of()), "空明细汇总为空串");
    }

    @Test
    void absentMockCatalogSkipsInsteadOfThrowing() throws Exception {
        long nodeId = nextNodeId();
        long poolId = db.insert("insert into ops_pool (name) values (?)", Arrays.asList("容错池"));
        db.execute("insert into ops_pool_node (pool_id, node_id) values (?, ?)",
                Arrays.asList(poolId, nodeId));
        // 精确摘掉 mock 源（SqlCatalog.removeSource 是测试装置：模拟 mock 插件被停用）
        int removed = SqlCatalog.removeSource("mock");
        assertTrue(removed > 0, "mock 源应摘掉若干 key");
        try {
            assertTrue(!SqlCatalog.keys().contains("mock.instance.usagesByNode"),
                    "前置：mock key 已不在目录");
            List<Map<String, Object>> usages = OpsNodeUsage.usages(context(), nodeId);
            assertEquals(1, usages.size(), "mock 缺席：该域查不到就跳过（不抛），池成员照常");
            assertEquals("POOL_MEMBER", usages.get(0).get("kind"));
        } finally {
            SqlCatalog.loadText("mock", Files.readString(
                    Path.of("app/modules/mock/sql/mock.sql"), StandardCharsets.UTF_8));
        }
        assertTrue(SqlCatalog.keys().contains("mock.instance.usagesByNode"), "目录恢复：mock key 回来了");
    }

    @Test
    void summaryCountsByKindAndIgnoresUnknownKind() {
        assertEquals("池成员 2 处", OpsNodeUsage.summary(List.of(
                Map.of("kind", "POOL_MEMBER", "name", "池甲"),
                Map.of("kind", "POOL_MEMBER", "name", "池乙"))), "只有池成员：不带实例段");
        assertEquals("挡板实例 3 个", OpsNodeUsage.summary(List.of(
                Map.of("kind", "MOCK_INSTANCE", "name", "实一"),
                Map.of("kind", "MOCK_INSTANCE", "name", "实二"),
                Map.of("kind", "MOCK_INSTANCE", "name", "实三"))), "只有实例：不带池段");
        assertEquals("池成员 1 处、挡板实例 1 个", OpsNodeUsage.summary(List.of(
                Map.of("kind", "POOL_MEMBER", "name", "池甲"),
                Map.of("kind", "MOCK_INSTANCE", "name", "实一"))), "两类并存用顿号拼接");
        assertEquals("", OpsNodeUsage.summary(List.of(Map.of("kind", "OTHER", "name", "未知"))),
                "未知 kind 两头都不算");
    }
}
