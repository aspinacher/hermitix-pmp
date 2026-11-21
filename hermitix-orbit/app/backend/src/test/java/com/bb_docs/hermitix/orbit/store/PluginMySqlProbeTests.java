package com.bb_docs.hermitix.orbit.store;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SchemaInitializer;
import com.bb_docs.hermitix.orbit.plugin.PluginLoader;
import com.bb_docs.hermitix.orbit.plugin.PluginRegistry;
import com.bb_docs.hermitix.orbit.plugin.PluginRuntime;
import com.bb_docs.hermitix.orbit.router.Router;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * **真 MySQL 插件 schema 迁移探针**（41 册 §3.2-4）：对真 MySQL 起一遍完整装载——
 * 内核 Flyway 基线 + 24 个插件各建 {@code <pluginId>_schema_history} 与各自表；
 * 未设置 {@code ORBIT_MYSQL_PROBE_URL} 时整体跳过，不进常规回归。
 */
class PluginMySqlProbeTests {

    @Test
    void everyPluginGetsItsOwnMigrationHistoryOnRealMySql() throws Exception {
        String url = System.getenv("ORBIT_MYSQL_PROBE_URL");
        assumeTrue(url != null && !url.isBlank(), "未设置 ORBIT_MYSQL_PROBE_URL，跳过真库探针");
        PlatformConfig config = new PlatformConfig();
        config.databaseUrl = url;
        String user = System.getenv("ORBIT_MYSQL_PROBE_USER");
        if (user != null && !user.isBlank()) {
            config.databaseUser = user;
        }
        config.databasePassword = System.getenv().getOrDefault("ORBIT_MYSQL_PROBE_PASSWORD", "");
        config.jwtSecret = "test-secret-test-secret-test-secret-32";
        config.pluginDir = "app/modules";

        Database database = new Database(config);
        try {
            SchemaInitializer.initialize(database, config);
            PluginRegistry registry = new PluginRegistry(
                    new com.bb_docs.hermitix.orbit.data.SystemConfigStore(database),
                    new com.bb_docs.hermitix.orbit.data.MenuConfigStore(database), true);
            Router router = new Router();
            new PluginRuntime(router, database, new PluginLoader(new ObjectMapper()), registry,
                    "mysql", new File(config.pluginDir)).start();

            // 1) 内核 Flyway 基线在位
            Map<String, Object> kernelHistory = database.queryOne(
                    "select count(1) as c from flyway_schema_history");
            assertNotNull(kernelHistory);
            assertTrue(((Number) kernelHistory.get("c")).intValue() >= 1, "内核 flyway_schema_history 至少含 V1");

            // 2) 24 个持有 schema 的插件各有一张 history 表且都到 V1
            List<String> withSchema = List.of(
                    "artifact", "audit", "chaos", "daily", "dataset", "defect", "diagnosis", "docs",
                    "executor", "knowledge", "mock", "note", "notification", "ops", "plan", "policy",
                    "project-board", "rbac", "report", "spec-automation", "spec-frontend",
                    "spec-performance", "spec-security", "testcase");
            for (String id : withSchema) {
                String table = id.replace("-", "_") + "_schema_history";
                Map<String, Object> row = database.queryOne(
                        "select count(1) as c from information_schema.tables where table_schema = database() and table_name = ?",
                        List.of(table));
                assertNotNull(row, id + " 应有 history 表");
                assertEquals(1L, ((Number) row.get("c")).longValue(), id + " history 表应在位（" + table + "）");
                Map<String, Object> hist = database.queryOne("select count(1) as c from " + table);
                assertNotNull(hist);
                assertTrue(((Number) hist.get("c")).intValue() >= 1, id + " 应至少应用了 V1");
            }

            // 3) 抽查两张表真能读写（mock_instance / pm_lane：首列自增回填由 store 层另证，这里只验存在与计数）
            Map<String, Object> lanes = database.queryOne("select count(1) as c from pm_lane");
            assertNotNull(lanes);
        } finally {
            database.close();
        }
    }
}
