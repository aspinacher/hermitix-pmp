package com.bb_docs.hermitix.seed.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 工作区打包：脚本/字典/样例/配置进包，产出目录与内部目录排除。 */
class PackServiceTest {

    @Test
    void packsWorkspaceButSkipsOutputAndInternals(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: GBK\n", StandardCharsets.UTF_8);
        Files.createDirectories(dir.resolve("scripts"));
        Files.writeString(dir.resolve("scripts/对账.groovy"),
                "dataset(\"x\") { rows 1 }\n", StandardCharsets.UTF_8);
        Files.createDirectories(dir.resolve("dicts"));
        Files.writeString(dir.resolve("dicts/机构号.csv"), "0012\n", StandardCharsets.UTF_8);

        // 这两处都不应进包
        Files.createDirectories(dir.resolve("output/某个批次"));
        Files.writeString(dir.resolve("output/某个批次/大文件.txt"), "产出\n", StandardCharsets.UTF_8);
        Files.createDirectories(dir.resolve(".hermitix-seed/plugins"));
        Files.writeString(dir.resolve(".hermitix-seed/plugins/x.jar"), "内部\n", StandardCharsets.UTF_8);

        Path archive = dir.resolve("pack.zip");
        PackService.Result result = PackService.pack(dir, archive);

        assertTrue(Files.exists(archive));
        assertEquals(3, result.entries(), "应打包 hermitix-seed.yaml + 2 个业务文件");
        assertEquals(64, result.sha256().length(), "应给出包自身的校验和");

        try (ZipFile zip = new ZipFile(archive.toFile())) {
            Set<String> names = zip.stream().map(ZipEntry::getName).collect(Collectors.toSet());
            assertTrue(names.contains("hermitix-seed.yaml"), names.toString());
            assertTrue(names.contains("scripts/对账.groovy"), names.toString());
            assertTrue(names.contains("dicts/机构号.csv"), names.toString());
            assertTrue(names.contains("pack-manifest.json"), "应附完整性清单");
            assertFalse(names.stream().anyMatch(n -> n.startsWith("output/")),
                    "产出目录不应进包：" + names);
            assertFalse(names.stream().anyMatch(n -> n.startsWith(".hermitix-seed/")),
                    "工具内部目录不应进包：" + names);
            assertFalse(names.contains("pack.zip"), "包自身不应进包");
        }
    }

    @Test
    void skipsConfiguredOutputRootEvenIfRenamed(@TempDir Path dir) throws Exception {
        // 产出根被配置改成「产出」，也应被排除（只认默认名 output 是不够的）
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "outputRoot: 产出\n", StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("脚本.groovy"),
                "dataset(\"x\") { rows 1 }\n", StandardCharsets.UTF_8);
        Files.createDirectories(dir.resolve("产出/某批次"));
        Files.writeString(dir.resolve("产出/某批次/大文件.txt"), "产出\n", StandardCharsets.UTF_8);

        Path archive = dir.resolve("out.zip");
        PackService.pack(dir, archive);

        try (ZipFile zip = new ZipFile(archive.toFile())) {
            Set<String> names = zip.stream().map(ZipEntry::getName).collect(Collectors.toSet());
            assertTrue(names.contains("脚本.groovy"), names.toString());
            assertFalse(names.stream().anyMatch(n -> n.startsWith("产出/")),
                    "配置里改过名的产出根也应排除：" + names);
        }
    }

    @Test
    void unpackRestoresFilesAndVerifies(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: GBK\n", StandardCharsets.UTF_8);
        Files.createDirectories(dir.resolve("scripts"));
        Files.writeString(dir.resolve("scripts/a.groovy"),
                "dataset(\"x\") { rows 1 }\n", StandardCharsets.UTF_8);
        Path archive = dir.resolve("p.zip");
        PackService.pack(dir, archive);

        Path dest = dir.resolve("解出");
        PackService.UnpackReport report = PackService.unpack(archive, dest);

        assertTrue(report.ok(), report.problems().toString());
        assertEquals(2, report.extracted());
        assertEquals("encoding: GBK\n", Files.readString(dest.resolve("hermitix-seed.yaml"), StandardCharsets.UTF_8));
        assertTrue(Files.exists(dest.resolve("scripts/a.groovy")));
    }

    /**
     * 回报必须带**包自身的 sha256**，且与 {@code pack} 报的值一致。
     *
     * <p>这是唯一能拦住「连同包内清单一起伪造」的带外信道：内容换掉、
     * 清单里的 sha256 同步改掉，逐条校验会全数通过（实测如此）。
     * unpack 若只丢一句"校验通过"而不给这个值，那条核对根本无从做起。
     */
    @Test
    void unpackReportsArchiveChecksumMatchingPack(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: GBK\n", StandardCharsets.UTF_8);
        Path archive = dir.resolve("p.zip");
        PackService.Result packed = PackService.pack(dir, archive);

        PackService.UnpackReport report =
                PackService.unpack(archive, dir.resolve("解出"));
        assertEquals(packed.sha256(), report.archiveSha256(),
                "unpack 报的包校验和必须与 pack 报的同一个值，否则收方无从核对");
    }

    @Test
    void unpackDetectsTamperedContent(@TempDir Path dir) throws Exception {
        Path archive = dir.resolve("坏包.zip");
        writeZip(archive, new String[][] {
                {"pack-manifest.json",
                        "{\"files\":[{\"name\":\"a.txt\",\"bytes\":5,\"sha256\":\"deadbeef\"}]}"},
                {"a.txt", "hello"}});

        PackService.UnpackReport report = PackService.unpack(archive, dir.resolve("out"));
        assertFalse(report.ok(), "内容与清单不符时应报不通过");
        assertTrue(report.problems().stream().anyMatch(p -> p.contains("校验和不符")),
                report.problems().toString());
    }

    @Test
    void unpackRejectsZipSlipEntries(@TempDir Path dir) throws Exception {
        Path archive = dir.resolve("坏包2.zip");
        writeZip(archive, new String[][] {
                {"pack-manifest.json", "{\"files\":[]}"},
                {"../逃逸.txt", "evil"}});

        Path dest = dir.resolve("out2");
        PackService.UnpackReport report = PackService.unpack(archive, dest);

        assertFalse(report.ok());
        assertTrue(report.problems().stream().anyMatch(p -> p.contains("zip-slip")),
                report.problems().toString());
        assertFalse(Files.exists(dir.resolve("逃逸.txt")), "不得写到目标目录之外");
    }


    /**
     * 绝对路径条目同样必须被拒。
     *
     * <p>既有 {@link #unpackRejectsZipSlipEntries} 只覆盖相对 {@code ../}。
     * 但 {@code base.resolve(absoluteName)} 在 Windows 上会**整体替换**成那个绝对路径，
     * 是另一条独立代码路径——实测（构造 {@code C:/.../evil.txt} 的 zip）确认它同样被拦下。
     * 少了这条，换台机器、换个 zip 构造方式就可能真的写出工作区。
     */
    @Test
    void unpackRejectsAbsolutePathEntries(@TempDir Path dir) throws Exception {
        Path archive = dir.resolve("abs.zip");
        Path escapeTo = dir.getParent().resolve("escaped_abs.txt");
        writeZip(archive, new String[][] {
                {"pack-manifest.json", "{\"files\":[]}"},
                {escapeTo.toString(), "evil"}});

        PackService.UnpackReport report = PackService.unpack(archive, dir.resolve("out"));
        assertFalse(report.ok(), report.problems().toString());
        assertTrue(report.problems().stream().anyMatch(p -> p.contains("zip-slip")),
                report.problems().toString());
        assertFalse(Files.exists(escapeTo), "绝对路径条目不得写到工作区外：" + escapeTo);
    }

    private static void writeZip(Path archive, String[][] entries) throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            for (String[] entry : entries) {
                zip.putNextEntry(new ZipEntry(entry[0]));
                zip.write(entry[1].getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
    }

    @Test
    void packIncludesChecksumsForEachFile(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: UTF-8\n", StandardCharsets.UTF_8);
        Path archive = dir.resolve("out.zip");
        PackService.pack(dir, archive);

        try (ZipFile zip = new ZipFile(archive.toFile())) {
            ZipEntry manifest = zip.getEntry("pack-manifest.json");
            assertTrue(manifest != null, "应有清单");
            String text = new String(zip.getInputStream(manifest).readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(text.contains("hermitix-seed.yaml"), text);
            assertTrue(text.contains("\"sha256\":"), text);
        }
    }
}
