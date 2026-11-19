package com.bb_docs.hermitix.orbit.store;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.LayoutStore;
import com.bb_docs.hermitix.orbit.data.MenuConfigStore;
import com.bb_docs.hermitix.orbit.data.SchemaInitializer;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * store 层双轨验证（h2 MODE=MySQL）：SchemaInitializer 基线脚本 + MyBatis XML mapper +
 * HikariCP 全链真实跑通——record 读方向构造器映射、insert 走可变载体回填自增 id、
 * 事务 SqlSession 手动 commit/rollback。MySQL 真库路径见 {@link MySqlProbeTests}。
 *
 * @author aspinacher
 * @since 2026-11-18
 */
class StoreMyBatisTests {

    private static Database database;

    @BeforeAll
    static void boot() {
        Path root = TestTemp.dir("store-mybatis-test");
        PlatformConfig config = new PlatformConfig();
        config.databaseUrl = "jdbc:h2:" + root.resolve("store.db").toString().replace('\\', '/')
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        SchemaInitializer.initialize(database, config);
    }

    @AfterAll
    static void close() {
        if (database != null) {
            database.close();
        }
    }

    @Test
    void configRecordRoundTripThroughConstructorMapping() {
        SystemConfigStore store = new SystemConfigStore(database);
        store.put("probe.key", "值甲");
        assertEquals("值甲", store.get("probe.key"), "record 读（构造器映射）后按 key 取回");
        assertEquals("值甲", store.all().get("probe.key"), "全量读与单键读同源");
        store.put("probe.key", "值乙");
        assertEquals("值乙", store.get("probe.key"), "upsert：第二次走 update 分支");
    }

    @Test
    void insertBackfillsGeneratedIdViaMutableCarrier() {
        LayoutStore store = new LayoutStore(database);
        long id = store.insert("probe-code", "探针方案", "pc", "PLATFORM", null,
                "{\"kind\":\"probe\"}", true, false, "2026-11-18T20:00:00");
        assertTrue(id > 0, "XML useGeneratedKeys/keyProperty 应把自增 id 回填进载体");
        Map<String, Object> row = store.byCode("probe-code");
        assertNotNull(row, "按 code 读回");
        assertEquals(id, ((Number) row.get("id")).longValue(), "回填 id 与库中主键一致");
        assertEquals("探针方案", row.get("name"));
    }

    @Test
    void setDefaultClearsSiblingsInOneTransaction() {
        LayoutStore store = new LayoutStore(database);
        long first = store.insert("probe-default-a", "方案甲", "pc", "PLATFORM", null, "{}", true, false, "2026-11-18T20:00:00");
        long second = store.insert("probe-default-b", "方案乙", "pc", "PLATFORM", null, "{}", false, false, "2026-11-18T20:00:00");
        store.setDefault(second, "PLATFORM", "pc", null, "2026-11-18T20:01:00");
        Map<String, Object> a = store.byId(first);
        Map<String, Object> b = store.byId(second);
        assertEquals(0, ((Number) a.get("isDefault")).intValue(), "同档旧默认被清掉");
        assertEquals(1, ((Number) b.get("isDefault")).intValue(), "新默认置上");
        assertNotEquals(a.get("id"), b.get("id"));
    }

    @Test
    void menuConfigReplaceAllRoundTrip() {
        MenuConfigStore store = new MenuConfigStore(database);
        store.replaceAll(List.of(
                Map.of("key", "probe.menu", "title", "探针菜单", "icon", "AppstoreOutlined",
                        "order", 7, "visible", true)));
        Map<String, Map<String, Object>> overrides = store.all();
        assertTrue(overrides.containsKey("probe.menu"), "全量覆盖后能读回");
        assertEquals("探针菜单", overrides.get("probe.menu").get("title"));
        assertEquals(7, ((Number) overrides.get("probe.menu").get("orderIndex")).intValue());
        store.reset();
        assertTrue(!store.all().containsKey("probe.menu"), "reset 清空全部覆盖值");
    }

    @Test
    void missingUrlFailsFastAndSqliteUrlIsRejected() {
        PlatformConfig blank = new PlatformConfig();
        IllegalStateException noUrl = assertThrows(IllegalStateException.class, () -> new Database(blank));
        assertTrue(noUrl.getMessage().contains("DB_URL"), "未配置时快速失败并给出配置指引");
        PlatformConfig sqlite = new PlatformConfig();
        sqlite.databaseUrl = "jdbc:sqlite:./var/data/legacy.db";
        IllegalStateException removed = assertThrows(IllegalStateException.class, () -> new Database(sqlite));
        assertTrue(removed.getMessage().contains("SQLite"), "sqlite URL 显式拒绝并说明迁移口径");
    }
}
