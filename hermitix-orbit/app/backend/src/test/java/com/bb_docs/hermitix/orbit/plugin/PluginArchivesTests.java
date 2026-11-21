package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.TestTemp;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 插件包解压：正常解压、重复解压不残留、以及**越界条目必须被拒绝**。
 *
 * @author aspinacher
 * @since 2026-10-04
 */
class PluginArchivesTests {

    @Test
    void extractsPackageIntoWorkDirectory() throws Exception {
        Path work = TestTemp.dir("archives");
        Path zip = work.resolve("demo.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            entry(out, "module.json", "{\"id\":\"demo\"}");
            entry(out, "db/schema-sqlite.sql", "create table if not exists t (id integer);");
        }

        Path target = work.resolve("out");
        PluginArchives.extract(zip.toFile(), target.toFile());

        assertTrue(Files.exists(target.resolve("module.json")));
        assertTrue(Files.exists(target.resolve("db/schema-sqlite.sql")));
    }

    @Test
    void repeatedExtractDoesNotLeaveStaleFiles() throws Exception {
        Path work = TestTemp.dir("archives-repeat");
        Path zip = work.resolve("demo.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            entry(out, "module.json", "{\"id\":\"demo\"}");
        }
        Path target = work.resolve("out");

        PluginArchives.extract(zip.toFile(), target.toFile());
        // 上一次留下的文件不该混进这一次的产物里
        Files.writeString(target.resolve("stale.txt"), "上一版残留");
        PluginArchives.extract(zip.toFile(), target.toFile());

        assertFalse(Files.exists(target.resolve("stale.txt")));
        assertTrue(Files.exists(target.resolve("module.json")));
    }

    @Test
    void rejectsEntryEscapingTargetDirectory() throws Exception {
        Path work = TestTemp.dir("archives-slip");
        Path zip = work.resolve("evil.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            entry(out, "../evil.txt", "pwned");
        }

        assertThrows(SecurityException.class,
                () -> PluginArchives.extract(zip.toFile(), work.resolve("out").toFile()));
        // 关键：文件必须没有真的落到目标目录之外
        assertFalse(Files.exists(work.resolve("evil.txt")));
    }

    /** 越界到「同前缀兄弟目录」也要被拒（`/a/b` 是 `/a/b-evil` 的前缀，前缀比较必须带分隔符）。 */
    @Test
    void rejectsSiblingPrefixEscape() throws Exception {
        Path work = TestTemp.dir("archives-sibling");
        Path zip = work.resolve("evil.zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            entry(out, "../archives-sibling-evil/x.txt", "pwned");
        }

        assertThrows(SecurityException.class,
                () -> PluginArchives.extract(zip.toFile(), work.resolve("target").toFile()));
    }

    private static void entry(ZipOutputStream out, String name, String content) throws Exception {
        out.putNextEntry(new ZipEntry(name));
        out.write(content.getBytes(StandardCharsets.UTF_8));
        out.closeEntry();
    }
}
