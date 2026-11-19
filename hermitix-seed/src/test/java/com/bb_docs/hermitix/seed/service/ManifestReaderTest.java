package com.bb_docs.hermitix.seed.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 运行清单读取：**清单是外部输入**，结构不对就要明确报错。
 *
 * <p>早先是「不是 Map 就跳过、字段缺了填 null/0」。那让一份被改坏或被截断的清单
 * 读起来像「就这么几个文件」——核验于是报「核验通过」，而实际漏掉大半个批次。
 */
class ManifestReaderTest {

    private static Path write(Path dir, String name, String json) throws Exception {
        Path f = dir.resolve(name);
        Files.writeString(f, json);
        return f;
    }

    @Test
    void readsWellFormedManifest(@TempDir Path dir) throws Exception {
        Path f = write(dir, "m.json", """
                {"runId":"r1","batch":"b1","script":"t.groovy","seed":20261109,
                 "params":{"机构号":"0012"},
                 "files":[{"name":"a.txt","bytes":6,"sha256":"AB"},
                          {"name":"b.csv","bytes":3,"sha256":"cd"}]}
                """);
        ManifestReader.Data data = ManifestReader.read(f);

        assertEquals("r1", data.runId());
        assertEquals(20261109L, data.seed());
        assertEquals(2, data.entries().size());
        assertEquals("a.txt", data.entries().get(0).name());
        assertEquals(6, data.entries().get(0).bytes());
        assertEquals("AB", data.entries().get(0).sha256());
    }

    /** 条目里混进非对象（字符串 / null）→ 报错并指出是第几条，不静默跳过。 */
    @Test
    void rejectsNonObjectEntry(@TempDir Path dir) throws Exception {
        Path f = write(dir, "bad.json", """
                {"runId":"r","script":"s","files":[
                    {"name":"a.txt","bytes":6,"sha256":"ab"},
                    "坏条目"]}
                """);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> ManifestReader.read(f));
        assertEquals(2, indexIn(ex.getMessage()), "应指出是第 2 条");
    }

    @Test
    void rejectsEntryWithoutName(@TempDir Path dir) throws Exception {
        Path f = write(dir, "noname.json", """
                {"runId":"r","script":"s","files":[{"bytes":6,"sha256":"ab"}]}
                """);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> ManifestReader.read(f));
        assertTrue(ex.getMessage().contains("缺少 name"), ex.getMessage());
    }

    /** 条目缺 sha256 → 报错。少了校验和就没法核验，不能当「通过」。 */
    @Test
    void rejectsEntryWithoutSha256(@TempDir Path dir) throws Exception {
        Path f = write(dir, "nosha.json", """
                {"runId":"r","script":"s","files":[{"name":"a.txt","bytes":6}]}
                """);
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> ManifestReader.read(f));
        assertTrue(ex.getMessage().contains("a.txt"), ex.getMessage());
        assertTrue(ex.getMessage().contains("sha256"), ex.getMessage());
    }

    @Test
    void rejectsFilesThatAreNotAList(@TempDir Path dir) throws Exception {
        Path f = write(dir, "notlist.json",
                "{\"runId\":\"r\",\"script\":\"s\",\"files\":{\"a\":1}}");
        assertThrows(IllegalArgumentException.class, () -> ManifestReader.read(f));
    }

    @Test
    void rejectsMissingFilesField(@TempDir Path dir) throws Exception {
        Path f = write(dir, "nofiles.json", "{\"runId\":\"r\",\"script\":\"s\"}");
        assertThrows(IllegalArgumentException.class, () -> ManifestReader.read(f));
    }

    /** seed 不是整数 → 报错并说明是哪个字段，而不是裸的 NumberFormatException。 */
    @Test
    void rejectsNonNumericSeedWithContext(@TempDir Path dir) throws Exception {
        Path f = write(dir, "badseed.json",
                "{\"runId\":\"r\",\"script\":\"s\",\"seed\":\"abc\",\"files\":[]}");
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> ManifestReader.read(f));
        assertTrue(ex.getMessage().contains("seed"), ex.getMessage());
    }

    private static int indexIn(String message) {
        for (String token : message.replace("，", " ").split("\\s+")) {
            try {
                return Integer.parseInt(token);
            } catch (NumberFormatException ignored) {
                // 继续找下一个 token
            }
        }
        return -1;
    }
}
