package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.store.StoreMigrations;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 内核 schema 落库（P2 数据层迁移后**双轨**）：
 *
 * <ul>
 *   <li>MySQL（生产）：Flyway 迁移 `classpath:db/migration`（V1 起追加不改历史；
 *       存量无迁移史的部署自动基线，表保留不重建）——schema 由 DB_URL 指定（钦定 `hermitix_orbit`）；</li>
 *   <li>h2（测试轨，MODE=MySQL）：直接执行同一批 V* 迁移脚本——Flyway 的 H2 解析器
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

    /** 内核 schema 落库（MySQL 走 Flyway；h2 测试轨执行同一批 V* 迁移脚本）。 */
    public static void initialize(Database database, PlatformConfig config) {
        loadSqlCatalog();
        if (config.databaseUrl != null && config.databaseUrl.startsWith("jdbc:mysql:")) {
            var result = StoreMigrations.migrate(database.dataSource());
            log.info("内核 schema 迁移完成（Flyway，classpath:db/migration）：执行 {} 个版本",
                    result.migrationsExecuted);
            return;
        }
        // 逐版本执行 db/migration/V*.sql（V1 基线起，按版本号升序）——与 MySQL 轨的 Flyway 同源同序：
        // 追加 Vn 不必改这里（内核脚本一律 create table if not exists / 幂等，重复执行安全）。
        for (String script : migrationScripts()) {
            int statements = database.runScript(script);
            log.info("内核建表脚本执行完成：{} 条语句", statements);
        }
    }


    /**
     * 读齐 classpath {@code db/migration} 下的内核迁移脚本（{@code V*.sql}，按文件名升序 = 版本升序）。
     *
     * <p>h2 测试轨与 MySQL 轨的 Flyway 读<b>同一批</b>脚本（一处定义）：MySQL 走 Flyway 解析，
     * h2 直接逐条执行——追加 {@code Vn} 两边同时生效，不必各写一份。</p>
     */
    private static List<String> migrationScripts() {
        List<String> scripts = new ArrayList<>();
        try {
            java.util.Enumeration<java.net.URL> roots = SchemaInitializer.class.getClassLoader().getResources("db/migration");
            List<File> files = new ArrayList<>();
            while (roots.hasMoreElements()) {
                java.net.URL url = roots.nextElement();
                if (!"file".equals(url.getProtocol())) {
                    continue;   // fat-jar 场景走 MySQL+Flyway 轨；h2 轨只在解包 classpath（测试）下用
                }
                File[] found = new File(url.toURI()).listFiles((dir, name) ->
                        name.startsWith("V") && name.endsWith(".sql"));
                if (found != null) {
                    files.addAll(List.of(found));
                }
            }
            files.sort(Comparator.comparing(File::getName));
            for (File file : files) {
                scripts.add(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            }
        } catch (Exception ex) {
            throw new IllegalStateException("读取内核迁移脚本失败：db/migration", ex);
        }
        if (scripts.isEmpty()) {
            throw new IllegalStateException("缺少内核基线脚本：db/migration/V*.sql");
        }
        return scripts;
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
