package com.bb_docs.hermitix.orbit.store;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.LayoutStore;
import com.bb_docs.hermitix.orbit.data.SchemaInitializer;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * **真 MySQL 探针**（统一规范 §12 数据层探针）：专用容器 mysql:8.4 起好后设
 * {@code ORBIT_MYSQL_PROBE_URL}（+ 可选 _USER/_PASSWORD）运行；未设置时整体跳过，
 * 不进常规回归。链路 = Flyway 迁移（V1）+ mapper CRUD 回读 + 迁移史核对。
 *
 * @author aspinacher
 * @since 2026-11-18
 */
class MySqlProbeTests {

    @Test
    void flywayMigrateAndMapperCrudOnRealMySql() {
        String url = System.getenv("ORBIT_MYSQL_PROBE_URL");
        assumeTrue(url != null && !url.isBlank(), "未设置 ORBIT_MYSQL_PROBE_URL，跳过真库探针");
        PlatformConfig config = new PlatformConfig();
        config.databaseUrl = url;
        String user = System.getenv("ORBIT_MYSQL_PROBE_USER");
        String password = System.getenv("ORBIT_MYSQL_PROBE_PASSWORD");
        if (user != null && !user.isBlank()) {
            config.databaseUser = user;
        }
        config.databasePassword = password == null ? "" : password;

        Database database = new Database(config);
        try {
            // 1) Flyway：jdbc:mysql → StoreMigrations.migrate（V1 基线）
            SchemaInitializer.initialize(database, config);

            // 2) 迁移史落库
            Map<String, Object> history = database.queryOne(
                    "select count(*) as c from flyway_schema_history");
            assertNotNull(history);
            assertTrue(((Number) history.get("c")).intValue() >= 1, "flyway_schema_history 至少含 V1");

            // 3) mapper CRUD 回读（record 构造器映射 + keyProperty 自增回填）
            SystemConfigStore configStore = new SystemConfigStore(database);
            configStore.put("probe.mysql", "真库写入");
            assertEquals("真库写入", configStore.get("probe.mysql"));
            assertEquals("真库写入", configStore.all().get("probe.mysql"));

            LayoutStore layoutStore = new LayoutStore(database);
            long id = layoutStore.insert("probe-mysql", "真库探针方案", "pc", "PLATFORM", null,
                    "{\"kind\":\"probe\"}", true, false, "2026-11-18T20:00:00");
            assertTrue(id > 0, "自增 id 回填（真库）");
            Map<String, Object> row = layoutStore.byCode("probe-mysql");
            assertNotNull(row);
            assertEquals(id, ((Number) row.get("id")).longValue());
            layoutStore.setDefault(id, "PLATFORM", "pc", null, "2026-11-18T20:01:00");
            assertEquals(1, ((Number) layoutStore.byId(id).get("isDefault")).intValue());

            // 4) 事务桥（DataAccess）在真库上可用（内核其余数据访问仍走它）
            long users = database.count("select count(*) from sys_user");
            assertTrue(users >= 0);

            // 5) utf8mb4 中文回读
            assertEquals("真库写入", configStore.get("probe.mysql"));
        } finally {
            database.close();
        }
    }
}
