package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 项目级对象存储解析：**没配 → 完全等同全局**；配了 → 在全局之上逐字段合并（空字段回落全局）；
 * 项目缓存与失效。用临时 SQLite（真实 `sys_project_config` 表与 SQL 目录）验证，不依赖服务。
 *
 * @author aspinacher
 * @since 2026-10-16
 */
class ScopedFileStoresTests {

    /** 每个用例的临时库（用完关闭，避免临时目录删不掉）。 */
    private Database database;

    private ScopedFileStores scoped;
    private ProjectConfigStore projectConfig;

    private void build(Path root) {
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("t.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        config.uploadDir = root.resolve("uploads").toString().replace('\\', '/');
        config.fileStore = "local";
        config.pluginEnabled = false;
        database = new Database(config);
        SchemaInitializer.initialize(database, config);
        projectConfig = new ProjectConfigStore(database);
        FileStore global = new SwitchableFileStore(config, new SystemConfigStore(database));
        scoped = new ScopedFileStores(config, projectConfig, global);
    }

    @AfterEach
    void tearDown() {
        if (database != null) {
            database.close();
        }
    }

    @Test
    void unconfiguredProjectIsExactlyGlobal(@TempDir Path root) {
        build(root);
        // 没配的项目：直接用全局那一路（同一实例）、生效设置与全局一致
        assertSame(scoped.global(), scoped.forProject(42));
        assertEquals(scoped.effective(0), scoped.effective(42));
        assertSame(scoped.global(), scoped.forProject(0));
    }

    @Test
    void projectLocalGetsOwnSubdirectory(@TempDir Path root) {
        build(root);
        projectConfig.put(7, "storage.s3.enabled", "false");
        StorageSettings effective = scoped.effective(7);
        assertEquals("local", effective.backend());
        assertTrue(effective.uploadDir().replace('\\', '/').endsWith("/projects/7"),
                "项目本地后端应落独立子目录：" + effective.uploadDir());
    }

    @Test
    void projectOverridesMergeFieldByField(@TempDir Path root) {
        build(root);
        projectConfig.put(8, "storage.s3.enabled", "true");
        projectConfig.put(8, "storage.s3.endpoint", "http://minio:9000");
        projectConfig.put(8, "storage.s3.bucket", "bucket-8");
        projectConfig.put(8, "storage.s3.accessKey", "ak8");
        projectConfig.put(8, "storage.s3.secretKey", "sk8");

        StorageSettings effective = scoped.effective(8);
        assertTrue(effective.isS3());
        assertEquals("http://minio:9000", effective.s3Endpoint());
        assertEquals("bucket-8", effective.s3Bucket());
        assertEquals("ak8", effective.s3AccessKey());

        // 逐项清除 → 回到全局
        for (String key : List.of("storage.s3.enabled", "storage.s3.endpoint", "storage.s3.bucket",
                "storage.s3.region", "storage.s3.accessKey", "storage.s3.secretKey")) {
            projectConfig.put(8, key, "");
        }
        assertEquals(scoped.effective(0), scoped.effective(8));
    }

    @Test
    void projectStoreIsCachedAndInvalidated(@TempDir Path root) {
        build(root);
        projectConfig.put(9, "storage.s3.enabled", "false");
        FileStore first = scoped.forProject(9);
        assertSame(first, scoped.forProject(9), "同一项目应命中缓存");

        scoped.invalidate(9);
        assertNotSame(first, scoped.forProject(9), "失效后应重建");
    }
}
