package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.plugin.builtin.post.ZipPostProcessor;
import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 输出后处理（docs/32 MDU-5）：checksum / zip 两个内置实例。
 *
 * <p>验收口径照 docs/32 §6：L2 产物对账（校验文件内容独立重算比对、zip 条目与
 * 时间戳逐项断言）+ L3（打包产物同样可核验、**可复现**——zip 字节必须跨次一致，
 * 这是 docs/32 §2 复现性红线在本件的落点）。
 */
class PostProcessorTest {

    private static Path runToBatch(@TempDir Path dir, String scriptBody) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: UTF-8\n", StandardCharsets.UTF_8);
        Path script = dir.resolve("订单造数.groovy");
        Files.writeString(script, scriptBody, StandardCharsets.UTF_8);
        WorkspaceConfig config = WorkspaceConfig.load(dir);
        ScriptDef def = config.apply(new ScriptLoader().load(script));
        var result = new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .run(def, new RunOptions(Map.of(), 1L, dir.resolve(config.outputRoot()),
                        config.batchPattern(), LocalDateTime.now(), script.toString(),
                        null, config.defaultEncoding()));
        return result.batchDir();
    }

    private static String artifactOf(Path batchDir, String suffix) throws Exception {
        try (var walk = Files.walk(batchDir)) {
            return Files.readString(walk.filter(p -> p.getFileName().toString().endsWith(suffix))
                    .findFirst().orElseThrow(), StandardCharsets.UTF_8);
        }
    }

    /** checksum：校验文件内容与独立重算的 SHA-256 一致，且入清单（verify 通过）。 */
    @Test
    void checksumSidecarMatchesContent(@TempDir Path dir) throws Exception {
        Path batch = runToBatch(dir, """
                dataset("订单") {
                    rows 3
                    field "单号", type: "seq", width: 4
                    output "文件", sink: "csv", path: "订单.csv",
                        post: [[type: "checksum", algorithm: "SHA-256"]]
                }
                """);

        Path data = batch.resolve("订单.csv");
        Path sidecar = batch.resolve("订单.csv.sha256");
        assertTrue(Files.exists(sidecar), "应产出校验文件：" + batch);

        byte[] expected = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(data));
        StringBuilder hex = new StringBuilder();
        for (byte b : expected) {
            hex.append(String.format("%02x", b));
        }
        assertEquals(hex + "  订单.csv\n", Files.readString(sidecar, StandardCharsets.UTF_8),
                "校验文件应为 sha256sum 兼容格式（两空格 + 相对批次目录的文件名）");
        assertTrue(Verifier.verify(batch).ok(), "校验文件也应入清单并核验通过");
    }

    /** zip：条目/顺序/固定时间戳逐项断言；打包产物可核验、**可按清单复现**。 */
    @Test
    void zipIsDeterministicAndRegistered(@TempDir Path dir) throws Exception {
        Path batch = runToBatch(dir, """
                dataset("订单") {
                    rows 3
                    field "单号", type: "seq", width: 4
                    output "文件", sink: "csv", path: "订单.csv",
                        post: [[type: "zip"]]
                }
                """);

        Path zip = batch.resolve("订单.zip");
        assertTrue(Files.exists(zip), "单产物默认取去扩展名 + .zip");
        try (ZipFile zf = new ZipFile(zip.toFile())) {
            List<? extends ZipEntry> entries = zf.stream().toList();
            assertEquals(1, entries.size());
            assertEquals("订单.csv", entries.get(0).getName());
            assertEquals(LocalDateTime.of(1980, 1, 1, 0, 0, 2).toEpochSecond(
                            java.time.ZoneOffset.UTC) * 1000,
                    entries.get(0).getTime(), "条目时间戳必须固定，否则 replay 永远不一致");
        }
        assertTrue(Verifier.verify(batch).ok(), "zip 应入清单并核验通过");

        var report = new Replayer(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .replay(batch, dir.resolve("replay"), dir);
        assertTrue(report.ok(), "同种子重跑 zip 应逐字节一致：" + report.notes());
    }

    /** 链式：checksum → zip，包里应同时有数据文件与校验文件。 */
    @Test
    void chainChecksumThenZip(@TempDir Path dir) throws Exception {
        Path batch = runToBatch(dir, """
                dataset("订单") {
                    rows 2
                    field "单号", type: "seq", width: 4
                    output "文件", sink: "csv", path: "订单.csv",
                        post: [[type: "checksum"], [type: "zip"]]
                }
                """);
        // 两个产物（数据 + 校验文件）→ 默认包名 bundle.zip
        try (ZipFile zf = new ZipFile(batch.resolve("bundle.zip").toFile())) {
            List<String> names = zf.stream().map(ZipEntry::getName).toList();
            assertEquals(List.of("订单.csv", "订单.csv.sha256"), names,
                    "前一个后处理的新增文件应进入后一个的处理范围：" + names);
        }
    }

    /** 未知 post 类型：报错附内置清单，不静默跳过。 */
    @Test
    void unknownPostTypeFails(@TempDir Path dir) {
        RuntimeException e = assertThrows(RuntimeException.class, () -> runToBatch(dir, """
                dataset("订单") {
                    rows 1
                    field "单号", type: "seq", width: 4
                    output "文件", sink: "csv", path: "订单.csv",
                        post: [[type: "不存在的"]]
                }
                """));
        assertTrue(e.getMessage() != null && e.getMessage().contains("未注册的输出后处理"),
                e.getMessage());
        assertTrue(e.getMessage().contains("checksum"), "要附内置清单：" + e.getMessage());
    }

    /** L1：空产物的 zip 必须报错——静默产出空包比失败更难排查。 */
    @Test
    void zipWithoutArtifactsFails(@TempDir Path dir) {
        var e = assertThrows(IllegalArgumentException.class,
                () -> new ZipPostProcessor().process(dir, List.of(), Map.of()));
        assertTrue(e.getMessage().contains("没有可打包的产物"), e.getMessage());
    }
}
