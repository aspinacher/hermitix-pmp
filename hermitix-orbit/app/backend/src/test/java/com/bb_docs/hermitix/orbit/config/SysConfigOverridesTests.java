package com.bb_docs.hermitix.orbit.config;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「基础配置」→ 环境变量覆盖 {@link SysConfigOverrides}：真 SQLite 跑真 SQL。
 *
 * <p>钉的是「**非空才覆盖、留空不动环境变量 / 内置默认**」这条收口规则——它是「界面上能配、但不配也
 * 能跑」的依据；脏值（采样填了非数字）不得把启动炸掉，退回默认即可。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class SysConfigOverridesTests {

    private static Database database;
    private static SystemConfigStore store;

    @BeforeAll
    static void openDatabase() throws Exception {
        // 内核 SQL 目录是全局的：其它测试装载过就复用，避免重复 key
        if (!SqlCatalog.keys().contains("kernel.config.get")) {
            try (InputStream in = SysConfigOverridesTests.class.getResourceAsStream("/db/sql/kernel.sql")) {
                SqlCatalog.loadText("kernel", new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        Path root = TestTemp.dir("sysconfig-overrides-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("cfg.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        DataAccess db = new DataAccess(database);
        db.execute("create table if not exists sys_config (config_key text primary key, config_value text)");
        store = new SystemConfigStore(database);
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clean() {
        new DataAccess(database).execute("delete from sys_config");
    }

    @Test
    void unsetKeysKeepDefaults() {
        PlatformConfig config = new PlatformConfig();
        config.accessLogEnabled = true;
        config.accessLogLevel = "INFO";
        config.accessLogSample = 1;

        SysConfigOverrides.apply(config, store);

        assertTrue(config.accessLogEnabled, "库里没配 → 不动默认");
        assertEquals("INFO", config.accessLogLevel);
        assertEquals(1, config.accessLogSample);
    }

    @Test
    void accessLogKeysOverrideConfig() {
        store.put("log.access.enabled", "false");
        store.put("log.access.level", "debug");
        store.put("log.access.sample", "10");
        PlatformConfig config = new PlatformConfig();
        config.accessLogEnabled = true;
        config.accessLogLevel = "INFO";
        config.accessLogSample = 1;

        SysConfigOverrides.apply(config, store);

        assertFalse(config.accessLogEnabled, "开关落库即为权威");
        assertEquals("debug", config.accessLogLevel, "级别原样带过（白名单在下游 AccessLog 收口）");
        assertEquals(10, config.accessLogSample);
    }

    @Test
    void blankAndDirtyValuesKeepDefaults() {
        store.put("log.access.level", "   ");
        store.put("log.access.sample", "not-a-number");
        PlatformConfig config = new PlatformConfig();
        config.accessLogLevel = "WARN";
        config.accessLogSample = 5;

        SysConfigOverrides.apply(config, store);

        assertEquals("WARN", config.accessLogLevel, "空白级别视为未设置");
        assertEquals(5, config.accessLogSample, "脏值不生效、也不该炸启动");
    }

    @Test
    void storageAndCacheOverlaysStillApply() {
        store.put("storage.s3.endpoint", "http://rustfs:9000");
        store.put("storage.s3.enabled", "true");
        store.put("cache.redis.url", "redis://cache:6379");
        PlatformConfig config = new PlatformConfig();

        SysConfigOverrides.apply(config, store);

        assertEquals("s3", config.fileStore, "开关开启切到 s3");
        assertEquals("http://rustfs:9000", config.s3Endpoint);
        assertEquals("redis://cache:6379", config.redisUrl);

        // 开关关闭是权威：即便地址还在，也强制回落默认后端
        store.put("storage.s3.enabled", "false");
        store.put("cache.redis.enabled", "false");
        SysConfigOverrides.apply(config, store);

        assertEquals("local", config.fileStore, "关 = 强制回落 local");
        assertNull(config.redisUrl, "关 Redis = 清空地址走进程内缓存");
    }
}
