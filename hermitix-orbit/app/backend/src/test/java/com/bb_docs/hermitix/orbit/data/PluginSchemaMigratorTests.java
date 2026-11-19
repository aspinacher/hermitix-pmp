package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.plugin.PluginLoader;
import com.bb_docs.hermitix.orbit.plugin.PluginManifest;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 插件 schema 落库迁移器（41 册 §3.2-4）：H2 测试轨跑迁移脚本 / 兼容期回退 / jar 包内读取 /
 * history 表名安全折叠。MySQL 真轨（每插件 Flyway）由真库探针覆盖（W5）。
 */
class PluginSchemaMigratorTests {

    private static Database database;

    @BeforeAll
    static void openDatabase() {
        Path root = TestTemp.dir("plugin-schema-migrator-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("mig.db").toString().replace('\\', '/')
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @Test
    void migrationScriptsRunOnH2TrackAndAreIdempotent(@TempDir Path root) throws Exception {
        Path plugin = pluginDir(root, "demo", null);
        write(plugin.resolve("db/migration/V1__init.sql"),
                "create table if not exists mig_thing(id bigint not null auto_increment primary key, name varchar(64));\n"
                        + "insert ignore into mig_thing (id, name) values (1, '种子');\n");

        int first = PluginSchemaMigrator.migrate(database, loaded(plugin));
        int second = PluginSchemaMigrator.migrate(database, loaded(plugin));
        assertTrue(first > 0, "首次应执行 V1");
        assertTrue(second > 0, "脚本幂等可重跑（create-if-not-exists + insert ignore）");
        assertEquals(1L, count("mig_thing"), "种子行只有一条（insert ignore 生效）");
    }

    @Test
    void legacySchemaFileStillWorksAsFallback(@TempDir Path root) throws Exception {
        Path plugin = pluginDir(root, "legacy", Map.of("mysql", "db/schema-mysql.sql"));
        write(plugin.resolve("db/schema-mysql.sql"),
                "create table if not exists mig_legacy(id bigint not null auto_increment primary key);\n");

        int applied = PluginSchemaMigrator.migrate(database, loaded(plugin, Map.of("mysql", "db/schema-mysql.sql")));
        assertEquals(1, applied, "兼容期回退执行一次建表脚本");
        assertTrue(tableExists("mig_legacy"), "回退路径建表成功");
    }

    @Test
    void declaredButMissingLegacyScriptIsTolerated(@TempDir Path root) throws Exception {
        Path plugin = pluginDir(root, "missing", Map.of("mysql", "db/nope.sql"));
        int applied = PluginSchemaMigrator.migrate(database, loaded(plugin));
        assertEquals(0, applied, "脚本不存在 → 跳过，不抛错");
    }

    @Test
    void pluginWithoutAnySchemaIsNoOp(@TempDir Path root) throws Exception {
        Path plugin = pluginDir(root, "empty", null);
        assertEquals(0, PluginSchemaMigrator.migrate(database, loaded(plugin)), "无表插件（占位）无操作");
    }

    @Test
    void jarPluginReadsMigrationsFromInsideArchive(@TempDir Path root) throws Exception {
        Path jar = root.resolve("withmig.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            zip.putNextEntry(new ZipEntry("plugin.json"));
            zip.write("{\"id\": \"jarmig\"}".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("db/migration/V1__init.sql"));
            zip.write("create table if not exists mig_jar(id bigint not null auto_increment primary key);\n"
                    .getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        PluginManifest manifest = new PluginManifest();
        manifest.id = "jarmig";
        PluginLoader.LoadedPlugin plugin = new PluginLoader.LoadedPlugin();
        plugin.manifest = manifest;
        plugin.directory = jar.toFile();

        PluginSchemaMigrator.migrate(database, plugin);
        assertTrue(tableExists("mig_jar"), "jar 包内迁移脚本被读到并执行");
    }

    @Test
    void historyTableNameIsMySqlSafe() {
        assertEquals("spec_performance_schema_history", PluginSchemaMigrator.historyTable("spec-performance"));
        assertEquals("demo_schema_history", PluginSchemaMigrator.historyTable("demo"));
        assertEquals("a_b_schema_history", PluginSchemaMigrator.historyTable("A b"));
    }

    // ---------- 夹具 ----------

    private static Path pluginDir(Path root, String id, Map<String, String> schema) throws IOException {
        Path dir = root.resolve(id);
        Files.createDirectories(dir);
        StringBuilder schemaJson = new StringBuilder();
        if (schema != null && !schema.isEmpty()) {
            schemaJson.append(",\"schema\":{");
            boolean first = true;
            for (Map.Entry<String, String> e : schema.entrySet()) {
                if (!first) {
                    schemaJson.append(',');
                }
                first = false;
                schemaJson.append('"').append(e.getKey()).append('"').append(':').append('"').append(e.getValue()).append('"');
            }
            schemaJson.append('}');
        }
        write(dir.resolve("plugin.json"), "{\"id\": \"" + id + "\"" + schemaJson + "}");
        return dir;
    }

    private static PluginLoader.LoadedPlugin loaded(Path dir) {
        return loaded(dir, null);
    }

    private static PluginLoader.LoadedPlugin loaded(Path dir, Map<String, String> schema) {
        PluginManifest manifest = new PluginManifest();
        manifest.id = dir.getFileName().toString();
        manifest.schema = schema;
        PluginLoader.LoadedPlugin plugin = new PluginLoader.LoadedPlugin();
        plugin.manifest = manifest;
        plugin.directory = dir.toFile();
        return plugin;
    }

    private static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private static long count(String table) {
        Map<String, Object> row = database.queryOne("select count(1) as c from " + table);
        assertNotNull(row);
        return ((Number) row.get("c")).longValue();
    }

    private static boolean tableExists(String name) {
        Map<String, Object> row = database.queryOne(
                "select count(1) as c from information_schema.tables where (table_schema = database() or table_schema = 'public') and table_name = ?",
                java.util.List.of(name));
        assertNotNull(row);
        return ((Number) row.get("c")).intValue() > 0;
    }

}
