package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkRegistry;
import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.service.DefaultPlugins;
import com.bb_docs.hermitix.seed.service.Issue;
import com.bb_docs.hermitix.seed.service.Replayer;
import com.bb_docs.hermitix.seed.service.RunOptions;
import com.bb_docs.hermitix.seed.service.ScriptValidator;
import com.bb_docs.hermitix.seed.service.Verifier;
import com.bb_docs.hermitix.seed.service.WorkspaceConfig;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * MDU-1 多段布局定长（docs/12 §5.1、docs/32 §3）：头/尾与正文**各按各的行宽**输出。
 *
 * <p>覆盖 docs/32 §6 的三层：L2 黄金产物（多行宽逐字节）+ 向后兼容（不开 ownWidth
 * 行为逐字节不变）+ L3（verify/replay 对多行宽文件同样成立）。
 */
class MultiSegmentFixedLengthTest {

    /** 双定长脚本：头 9 字节 + 明细 12 字节 + 尾 8 字节，记录类型码 H/T 区分。 */
    private static final String MULTI = """
            dataset("订单") {
                rows 3
                field "单号", type: "seq", width: 4
                field "备注", type: "const", value: "OK"
                output "文件", sink: "fixed-file", path: "{entity}.txt", lineSep: "LF",
                    columns: [
                        [field: "单号", at: 0, len: 4],
                        [field: "备注", at: 4, len: 8]
                    ],
                    header: [code: "H", ownWidth: true,
                             columns: [[value: "const:20261111", at: 1, len: 8]]],
                    trailer: [code: "T", ownWidth: true,
                              columns: [[value: "count", at: 1, len: 7,
                                         align: "right", pad: "0"]]]
            }
            """;

    private static final String BODY_LINE = "0001OK      ";

    private static ScriptDef def(String scriptBody) {
        try {
            Path file = Files.createTempFile("mdu1-", ".groovy");
            file.toFile().deleteOnExit();
            Files.writeString(file, scriptBody, StandardCharsets.UTF_8);
            return new ScriptLoader().load(file);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Path runToBatch(@TempDir Path dir, String scriptBody) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: UTF-8\n", StandardCharsets.UTF_8);
        Path script = dir.resolve("订单造数.groovy");
        Files.writeString(script, scriptBody, StandardCharsets.UTF_8);
        WorkspaceConfig config = WorkspaceConfig.load(dir);
        ScriptDef def = config.apply(new ScriptLoader().load(script));
        var result = new com.bb_docs.hermitix.seed.service.RunService(
                DefaultPlugins.generators(), DefaultPlugins.sinks())
                .run(def, new RunOptions(Map.of(), 1L, dir.resolve(config.outputRoot()),
                        config.batchPattern(), LocalDateTime.now(), script.toString(),
                        null, config.defaultEncoding()));
        return result.batchDir();
    }

    private static String artifactOf(Path batchDir) throws Exception {
        try (var walk = Files.walk(batchDir)) {
            Path file = walk.filter(p -> p.getFileName().toString().endsWith(".txt"))
                    .findFirst().orElseThrow();
            return Files.readString(file, StandardCharsets.UTF_8);
        }
    }

    /** L2 黄金：头 9 字节、明细 12 字节、尾 8 字节，逐字节断言。 */
    @Test
    void ownWidthProducesMultiWidthGoldenFile(@TempDir Path dir) throws Exception {
        String content = artifactOf(runToBatch(dir, MULTI));

        // 定长输出行间以 lineSep 连接，末行（尾行）不带结尾换行——钉住现状
        List<String> lines = List.of(content.split("\n"));
        assertEquals(5, lines.size(), "头 + 3 明细 + 尾：" + lines);
        assertEquals("H20261111", lines.get(0), "头行按自身 9 字节输出");
        assertEquals(List.of(BODY_LINE, "0002OK      ", "0003OK      "),
                lines.subList(1, 4), "明细行 12 字节");
        assertEquals("T0000003", lines.get(4), "尾行按自身 8 字节输出，笔数右对齐补零回填 3");
    }

    /** 向后兼容：不开 ownWidth 时头/尾补齐到正文行宽——docs/22 §12 的实跑产物不变。 */
    @Test
    void withoutOwnWidthKeepsPaddedBodyWidth(@TempDir Path dir) throws Exception {
        String legacy = MULTI.replace("ownWidth: true,", "");
        String content = artifactOf(runToBatch(dir, legacy));

        List<String> lines = List.of(content.split("\n"));
        assertEquals(5, lines.size());
        for (String line : lines) {
            assertEquals(12, line.length(), "不开 ownWidth 时所有行都应补齐到正文行宽：" + line);
        }
        assertEquals("H20261111   ", lines.get(0), "头行补空格到 12 字节");
        assertEquals("T0000003    ", lines.get(4), "尾行补空格到 12 字节");
    }

    /** 未声明 ownWidth 且块比正文宽 → open 期报错（防止静默截断合计数字）。 */
    @Test
    void widerBlockWithoutOwnWidthStillFails(@TempDir Path dir) {
        String wider = MULTI.replace("ownWidth: true,", "")
                .replace("at: 1, len: 8", "at: 1, len: 16");
        // RunService 会把 open 期的 IllegalArgumentException 包一层再抛，消息保留
        RuntimeException e = assertThrows(RuntimeException.class,
                () -> runToBatch(dir, wider));
        assertTrue(e.getMessage() != null && e.getMessage().contains("ownWidth"),
                "报错要指路 ownWidth：" + e.getMessage());
    }

    /** L0/L1：宽度不一致且未声明 → check 警告 SINK17；声明后不再警告。 */
    @Test
    void checkWarnsOnWidthMismatchWithoutOwnWidth() {
        ScriptValidator validator = new ScriptValidator(
                DefaultPlugins.generators(), DefaultPlugins.sinks());

        List<Issue> warned = validator.validate(def(MULTI
                .replace("code: \"H\", ownWidth: true,", "code: \"H\",")));
        assertTrue(warned.stream().anyMatch(i -> i.code().equals("HERMITIX-SEED-SINK17")
                        && !i.isError()),
                "未声明 ownWidth 且行宽不一致应出 SINK17 警告：" + warned);

        assertTrue(validator.validate(def(MULTI)).stream()
                        .noneMatch(i -> i.code().equals("HERMITIX-SEED-SINK17")),
                "声明 ownWidth 后不应再警告");
    }

    /** L3：多行宽文件同样可核验、可按清单逐字节复现。 */
    @Test
    void multiWidthBatchVerifiesAndReplays(@TempDir Path dir) throws Exception {
        Path batch = runToBatch(dir, MULTI);

        assertTrue(Verifier.verify(batch).ok(), "多行宽产物应核验通过");

        var report = new Replayer(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .replay(batch, dir.resolve("output"), dir);
        assertTrue(report.ok(), "复现应逐字节一致：" + report.notes());
    }
}
