package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.script.ScriptLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 综合场景三：**运行中途失败**时，产物与清单的状态。
 *
 * <p>前两条综合测试覆盖顺利路径；这条专攻异常路径——那是唯一还没被组合覆盖的方向，
 * 也最容易出问题：{@code RunService.runOutput} 的 finally 会关 sink 并把**已产出的文件**
 * 收进 manifest，但 {@code run} 末尾的 {@code manifest.write} 在异常抛出时**根本不会执行**。
 * 于是磁盘上留着半批文件、却没有清单——用户拿到一个「看起来正常其实残缺」的批次目录。
 */
class CompositeFailurePathTest {

    /** 跑一趟，返回批次目录（不论成功失败）。 */
    private static Path runOnce(Path dir, String body, Map<String, String> params) throws Exception {
        Path scriptFile = dir.resolve("f.groovy");
        Files.writeString(scriptFile, body, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: GBK\n",
                StandardCharsets.UTF_8);
        RunResult result = new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .run(new ScriptLoader().load(scriptFile),
                        new RunOptions(params, 20261109L, dir.resolve("out"), null,
                                java.time.LocalDateTime.of(2026, 11, 9, 10, 0, 0)));
        return result.batchDir();
    }

    /**
     * 字段校验失败（{@code onFail: "error"}）时，运行必须抛出、且不能写出清单。
     */
    @Test
    void failingFieldCheckLeavesNoMisleadingManifest(@TempDir Path dir) throws Exception {
        // 第 2 行的年龄 200 超出 max 100 → onFail error → 抛异常
        String script = """
                dataset("客户") {
                    rows 3
                    field "custNo", type: "seq", prefix: "C", width: 4
                    field "年龄", type: "int", min: 1, max: 100,
                        check: [min: 500, onFail: "error"]
                    output "定长", sink: "fixed-file", path: "{entity}.txt",
                        encoding: "GBK", lineSep: "LF",
                        columns: [
                            [field: "custNo", at: 0, len: 6],
                            [field: "年龄",   at: 6, len: 4, align: "right", pad: "0"]
                        ]
                }
                """;

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> runOnce(dir, script, Map.of()));
        assertTrue(ex.getMessage() != null && !ex.getMessage().isBlank(),
                "异常应带可读信息");

        Path out = dir.resolve("out");
        if (!Files.isDirectory(out)) {
            return;   // 一行都没写出来——最干净的情形
        }
        // 若有批次目录，里面**不应有 manifest.json**（否则是个残缺却看似完整的批次）
        try (var walk = Files.walk(out)) {
            boolean hasManifest = walk.anyMatch(p -> p.getFileName().toString().equals("manifest.json"));
            assertFalse(hasManifest,
                    "失败的运行不应写出 manifest.json——否则用户会以为这批数据是完整的");
        }
    }

    /**
     * 半途失败时，**已打开的输出端必须被关闭**（否则文件句柄泄漏、内容不落盘）。
     *
     * <p>这条守住 RunService 的 finally：即使 generate 抛异常，opened 里的 sink 也要 close。
     */
    @Test
    void openedSinksAreClosedEvenWhenGenerationFails(@TempDir Path dir) throws Exception {
        // 用一个必然失败的字段（onFail error + 越界值），但输出端能正常开
        String script = """
                dataset("客户") {
                    rows 3
                    field "custNo", type: "seq", prefix: "C", width: 4
                    field "坏字段", type: "int", min: 1, max: 900,
                        check: [min: 8000, onFail: "error"]
                    output "定长", sink: "fixed-file", path: "{entity}.txt",
                        encoding: "GBK", lineSep: "LF",
                        columns: [
                            [field: "custNo", at: 0, len: 6],
                            [field: "坏字段", at: 6, len: 6, align: "right", pad: "0"]
                        ]
                }
                """;
        Path scriptFile = dir.resolve("bad.groovy");
        Files.writeString(scriptFile, script, StandardCharsets.UTF_8);

        assertThrows(RuntimeException.class, () ->
                new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                        .run(new ScriptLoader().load(scriptFile),
                                new RunOptions(Map.of(), 20261109L, dir.resolve("out"), null,
                                        java.time.LocalDateTime.of(2026, 11, 9, 10, 0, 0))));

        // 已写出的文件内容应是**完整的行**（sink 被 close 过，缓冲已刷盘），
        // 而不是停在半行——否则说明 finally 没关 sink
        try (var walk = Files.walk(dir.resolve("out"))) {
            walk.filter(p -> p.toString().endsWith(".txt"))
                    .forEach(p -> {
                        try {
                            for (String line : Files.readAllLines(p,
                                    java.nio.charset.Charset.forName("GBK"))) {
                                assertEquals(12, line.getBytes(java.nio.charset.Charset.forName("GBK")).length,
                                        "落盘的行必须完整（sink 已关闭、缓冲已刷）：" + line);
                            }
                        } catch (java.io.IOException e) {
                            throw new RuntimeException(e);
                        }
                    });
        }
    }

    /**
     * 输出路径越界（{@code ../}）在**开写之前**就被拒绝，不落任何文件。
     */
    @Test
    void pathEscapeIsRejectedBeforeAnyWrite(@TempDir Path dir) throws Exception {
        String script = """
                dataset("客户") {
                    rows 2
                    field "custNo", type: "seq", prefix: "C", width: 4
                    output "o", sink: "fixed-file", path: "../越界.txt",
                        encoding: "GBK", lineSep: "LF",
                        columns: [ [field: "custNo", at: 0, len: 6] ]
                }
                """;
        Path scriptFile = dir.resolve("esc.groovy");
        Files.writeString(scriptFile, script, StandardCharsets.UTF_8);

        assertThrows(IllegalArgumentException.class, () ->
                new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                        .run(new ScriptLoader().load(scriptFile),
                                new RunOptions(Map.of(), 20261109L, dir.resolve("out"), null,
                                        java.time.LocalDateTime.of(2026, 11, 9, 10, 0, 0))));

        assertTrue(Files.notExists(dir.resolve("越界.txt")),
                "越界路径不得在批次目录外落文件");
    }
}
