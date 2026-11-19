package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.store.StoreMigrations;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 内核 schema 落库（P2 数据层迁移后**双轨**）：
 *
 * <ul>
 *   <li>MySQL（生产）：Flyway 迁移 `classpath:db/migration`（V1 起追加不改历史；
 *       存量无迁移史的部署自动基线，表保留不重建）——schema 由 DB_URL 指定（钦定 `hermitix_orbit`）；</li>
 *   <li>h2（测试轨，MODE=MySQL）：直接执行同一份 V1 基线脚本——Flyway 的 H2 解析器
 *       不认 MySQL 方言尾巴（INSERT IGNORE / ENGINE=InnoDB），脚本执行对双方言等价。</li>
 * </ul>
 *
 * <p>旧 `db/schema-sqlite.sql / db/schema-mysql.sql` 已由 V1 基线单源化取代（一处定义）。
 * 插件自带的 DDL 不在这里：插件 `db/migration` 由 {@code PluginSchemaMigrator} 在装载时按同构双轨落库
 * （41 册 §3.2-4，history 表 {@code <pluginId>_schema_history}）。</p>
 *
 * @author aspinacher
 * @since 2026-10-08
 */
public final class SchemaInitializer {

    private static final Logger log = LoggerFactory.getLogger(SchemaInitializer.class);

    private SchemaInitializer() {
    }

    /** 内核 schema 落库（MySQL 走 Flyway；h2 测试轨执行同一份 V1 基线脚本）。 */
    public static void initialize(Database database, PlatformConfig config) {
        loadSqlCatalog();
        if (config.databaseUrl != null && config.databaseUrl.startsWith("jdbc:mysql:")) {
            var result = StoreMigrations.migrate(database.dataSource());
            log.info("内核 schema 迁移完成（Flyway，classpath:db/migration）：执行 {} 个版本",
                    result.migrationsExecuted);
            return;
        }
        String resource = "db/migration/V1__hermitix_orbit_baseline.sql";
        try (InputStream stream = SchemaInitializer.class.getClassLoader().getResourceAsStream(resource)) {
            if (stream == null) {
                throw new IllegalStateException("缺少内核基线脚本：" + resource);
            }
            int statements = database.runScript(new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            log.info("内核建表完成（V1 基线脚本）：{} 条语句", statements);
        } catch (IOException ex) {
            throw new IllegalStateException("读取内核基线脚本失败：" + resource, ex);
        }
    }

    /** 载入**内核 SQL 目录**（`db/sql/kernel.sql`）——内核处理器按 key 引用，源码不含 SQL 字面量。 */
    public static void loadSqlCatalog() {
        SqlCatalog.clear();   // 启动即从零装载（重复装载会撞 key；也保证测试里反复起应用是确定的）
        String resource = "db/sql/kernel.sql";
        try (InputStream stream = SchemaInitializer.class.getClassLoader().getResourceAsStream(resource)) {
            if (stream == null) {
                log.info("无内核 SQL 目录（{}），跳过", resource);
                return;
            }
            SqlCatalog.loadText(SqlCatalog.KERNEL_SOURCE, new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            log.info("内核 SQL 目录已载入：{}", resource);
        } catch (IOException ex) {
            throw new IllegalStateException("读取内核 SQL 目录失败：" + resource, ex);
        }
    }
}
