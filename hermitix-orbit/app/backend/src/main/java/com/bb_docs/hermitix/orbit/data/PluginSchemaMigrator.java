package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.plugin.PluginLoader;
import com.bb_docs.hermitix.orbit.plugin.PluginManifest;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * **插件 schema 落库**（41 册 §3.2-4：插件侧集中迁移，history 表按 {@code <pluginId>_} 前缀）。
 *
 * <p>每个插件自带 {@code db/migration/Vn__*.sql}（V1 起追加不改历史，规范 §5）；
 * 内核在装载插件时调用本类：</p>
 * <ul>
 *   <li><b>MySQL（生产）</b>：为该插件起一个 Flyway 实例，history 表 {@code <pluginId>_schema_history}，
 *       {@code baselineOnMigrate(true)}——存量库（compose 时代 runScript 建的表）自动基线、表保留不重建；
 *       新装插件 = 执行其未应用的版本；</li>
 *   <li><b>h2（测试轨，MODE=MySQL）</b>：按版本序直接执行同一批脚本——与内核 V1 同构：
 *      Flyway 的 H2 解析器不认 MySQL 方言尾巴（INSERT IGNORE / ENGINE=InnoDB），
 *      脚本执行对双方言等价（插件 DDL 一律 create-if-not-exists + insert ignore，幂等可重跑）。</li>
 * </ul>
 *
 * <p><b>兼容期回退</b>：老 jar/zip 插件仍只有 {@code db/schema-<dialect>.sql}（无 migration 目录）时，
 * 回退到旧行为——按清单 {@code schema} 段执行该脚本一次（幂等由 create-if-not-exists 保证）。
 * 回退路径只服务兼容期，新插件一律 {@code db/migration}。</p>
 *
 * <p>插件卸载不回滚（与迁移前行为一致，41 册 §3.3）——history 行保留，重装即无操作。</p>
 */
public final class PluginSchemaMigrator {

    private static final Logger log = LoggerFactory.getLogger(PluginSchemaMigrator.class);

    /** 迁移目录在插件内的相对位置（目录插件 = 文件系统，jar 插件 = 包内条目）。 */
    private static final String MIGRATION_DIR = "db/migration";

    private PluginSchemaMigrator() {
    }

    /**
     * 落库一个插件的 schema。幂等；已最新时为无操作。
     *
     * @return 执行的迁移版本数（h2 轨为执行的脚本条数）；无迁移也无回退脚本时为 0
     */
    public static int migrate(Database database, PluginLoader.LoadedPlugin plugin) {
        String pluginId = plugin.manifest.id;
        List<NamedSql> migrations = readMigrations(plugin);
        if (!migrations.isEmpty()) {
            if (isMySql(database)) {
                return flywayPerPlugin(database.dataSource(), database, pluginId, plugin, migrations);
            }
            int statements = 0;
            for (NamedSql sql : migrations) {
                statements += database.runScript(sql.content());
                log.info("插件 {} 建表完成（V 脚本 {}）：累计 {} 条语句", pluginId, sql.name(), statements);
            }
            return migrations.size();
        }
        return legacyRunSchema(database, plugin);
    }

    /** history 表名：{@code <pluginId>_schema_history}（非字面字符折叠为下划线，MySQL 标识符安全）。 */
    static String historyTable(String pluginId) {
        return pluginId.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_") + "_schema_history";
    }

    // ---------- MySQL 轨：每插件一个 Flyway 实例 ----------

    /**
     * 每插件一个 Flyway 实例（history 表 {@code <pluginId>_schema_history}）。
     *
     * <p>locations 一律走**文件系统**：目录插件直接指其 {@code db/migration}；jar 插件先把包内条目
     * 落临时目录再指过去——绕开「插件类加载器隔离导致 classpath: 扫不到」的老问题
     * （Flyway 的 FluentConfiguration 也没有 classLoader 入口）。</p>
     */
    private static int flywayPerPlugin(DataSource dataSource, Database database, String pluginId,
                                        PluginLoader.LoadedPlugin plugin, List<NamedSql> migrations) {
        boolean staged = !(plugin.directory != null && plugin.directory.isDirectory());
        Path dir = staged
                ? stageToTemp(pluginId, migrations)
                : new File(plugin.directory, MIGRATION_DIR).toPath();
        try {
            String historyTable = historyTable(pluginId);
            var cfg = Flyway.configure()
                    .dataSource(dataSource)
                    .locations("filesystem:" + dir.toAbsolutePath())
                    .table(historyTable)
                    .validateOnMigrate(true);
            // 三分支（共享 schema 上 Flyway 的「非空即基线」启发式会误伤后续插件，必须自己判）：
            // ① 有 history     → 正常 migrate（应用未执行的版本）；
            // ② 无 history 但表已在（存量库：compose 时代 runScript 建的）→ 基线到 V1 标记已应用、表保留不重建；
            // ③ 无 history 也无表（新库/新插件）→ 基线到 0 再 migrate，真正执行 V1..Vn。
            int executed;
            if (historyTableExists(database, historyTable)) {
                executed = cfg.load().migrate().migrationsExecuted;
                if (executed > 0) {
                    log.info("插件 {} schema 迁移完成（Flyway，history={}）：执行 {} 个版本（{} 个脚本在位）",
                            pluginId, historyTable, executed, migrations.size());
                }
            } else if (ownTablesExist(database, firstTableOf(migrations))) {
                cfg.load().baseline();
                log.info("插件 {} schema 基线完成（存量库，history={}，表保留不重建）", pluginId, historyTable);
                executed = 0;
            } else {
                cfg.baselineVersion("0").load().baseline();
                executed = cfg.load().migrate().migrationsExecuted;
                log.info("插件 {} schema 迁移完成（Flyway 新库，history={}）：执行 {} 个版本",
                        pluginId, historyTable, executed);
            }
            return executed;
        } finally {
            if (staged) {
                deleteTree(dir);   // 临时目录随手清（目录插件的是源码树，不能碰）
            }
        }
    }

    /** history 表探测 SQL（外置于 resources/db/sql/kernel/schema-migrator.sql——合规规范「源码不含 SQL 字面量」）。 */
    private static final String HISTORY_EXISTS_SQL = loadResource("/db/sql/kernel/schema-migrator.sql");

    private static String loadResource(String path) {
        try (var in = PluginSchemaMigrator.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("缺失资源：" + path);
            }
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim()
                    .replaceAll("(?m)^--.*$", "").trim();  // 去注释行
        } catch (IOException ex) {
            throw new IllegalStateException("读取资源失败：" + path, ex);
        }
    }

    /** history 表是否已在（information_schema；双方言口径同 PluginRuntimeTests.tableExists）。 */
    private static boolean historyTableExists(Database database, String table) {
        Map<String, Object> row = database.queryOne(
                HISTORY_EXISTS_SQL,
                List.of(table));
        return row != null && ((Number) row.get("c")).intValue() > 0;
    }

    /** 插件自己的表是否已在（取首个迁移脚本里的 create table 目标；没有建表语句返回 false）。 */
    private static boolean ownTablesExist(Database database, String table) {
        if (table == null) {
            return false;
        }
        return historyTableExists(database, table);
    }

    /** 从迁移脚本里提第一个 {@code create table [if not exists] <name>} 的表名（判存量用）。 */
    private static String firstTableOf(List<NamedSql> migrations) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?i)create\\s+table\\s+(?:if\\s+not\\s+exists\\s+)?([a-z0-9_]+)")
                .matcher(migrations.isEmpty() ? "" : migrations.get(0).content());
        return m.find() ? m.group(1) : null;
    }

    /** 把 jar 包内迁移脚本落到临时目录（Flyway 只认文件系统/类路径，插件类加载器隔离用不上）。 */
    private static Path stageToTemp(String pluginId, List<NamedSql> migrations) {
        try {
            Path dir = Files.createTempDirectory("flyway-" + pluginId + "-");
            for (NamedSql sql : migrations) {
                Files.writeString(dir.resolve(sql.name()), sql.content(), StandardCharsets.UTF_8);
            }
            return dir;
        } catch (IOException ex) {
            throw new IllegalStateException("暂存插件迁移脚本失败：" + pluginId, ex);
        }
    }

    private static void deleteTree(Path dir) {
        try (var walk = Files.walk(dir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // 临时目录清理失败无副作用（OS 临时目录兜底）
                }
            });
        } catch (IOException ignored) {
            // 同上
        }
    }

    private static boolean isMySql(Database database) {
        return database.jdbcUrl().startsWith("jdbc:mysql:");
    }

    // ---------- 读迁移脚本（目录 / jar 两态） ----------

    private static List<NamedSql> readMigrations(PluginLoader.LoadedPlugin plugin) {
        List<NamedSql> out = new ArrayList<>();
        File dir = plugin.directory;
        if (dir != null && dir.isDirectory()) {
            File migration = new File(dir, MIGRATION_DIR);
            File[] files = migration.listFiles((d, name) -> name.endsWith(".sql"));
            if (files == null) {
                return out;
            }
            for (File file : files) {
                try {
                    out.add(new NamedSql(file.getName(),
                            Files.readString(file.toPath(), StandardCharsets.UTF_8)));
                } catch (IOException ex) {
                    throw new IllegalStateException("读取插件迁移脚本失败：" + plugin.manifest.id + "/" + file.getName(), ex);
                }
            }
        } else if (dir != null && dir.isFile()) {
            try (ZipFile zip = new ZipFile(dir)) {
                List<String> names = new ArrayList<>();
                java.util.Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    String name = entries.nextElement().getName();
                    if (name.startsWith(MIGRATION_DIR + "/") && name.endsWith(".sql")) {
                        names.add(name);
                    }
                }
                for (String name : names) {
                    try (java.io.InputStream in = zip.getInputStream(zip.getEntry(name))) {
                        out.add(new NamedSql(name.substring(name.lastIndexOf('/') + 1),
                                new String(in.readAllBytes(), StandardCharsets.UTF_8)));
                    }
                }
            } catch (IOException ex) {
                throw new IllegalStateException("读取插件包内迁移脚本失败：" + plugin.manifest.id, ex);
            }
        }
        out.sort(Comparator.comparing(NamedSql::name));
        return out;
    }

    // ---------- 兼容期：旧清单 schema 段 ----------

    private static int legacyRunSchema(Database database, PluginLoader.LoadedPlugin plugin) {
        PluginManifest manifest = plugin.manifest;
        String dialect = database.config().dialect;
        String script = manifest.schema == null ? null : manifest.schema.get(dialect);
        if (script == null || script.isEmpty()) {
            return 0;   // 无 schema 声明（占位插件本就无表）
        }
        String sql = null;
        File dir = plugin.directory;
        if (dir != null && dir.isDirectory()) {
            File file = new File(dir, script);
            if (!file.isFile()) {
                log.warn("插件 {} 声明的建表脚本不存在：{}", manifest.id, script);
                return 0;
            }
            try {
                sql = Files.readString(file.toPath(), StandardCharsets.UTF_8);
            } catch (IOException ex) {
                throw new IllegalStateException("读取插件建表脚本失败：" + manifest.id + "/" + script, ex);
            }
        } else if (dir != null && dir.isFile()) {
            try (ZipFile zip = new ZipFile(dir)) {
                ZipEntry entry = zip.getEntry(script);
                if (entry == null) {
                    log.warn("插件 {} 的包内没有建表脚本：{}", manifest.id, script);
                    return 0;
                }
                try (java.io.InputStream in = zip.getInputStream(entry)) {
                    sql = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            } catch (IOException ex) {
                throw new IllegalStateException("读取插件包内建表脚本失败：" + manifest.id, ex);
            }
        }
        int statements = database.runScript(sql);
        log.info("插件 {} 建表脚本已执行（兼容期 runSchema {}）：{} 条语句", manifest.id, script, statements);
        return 1;
    }

    /** 一个迁移脚本：文件名（版本序）+ 内容。 */
    private record NamedSql(String name, String content) {
    }
}
