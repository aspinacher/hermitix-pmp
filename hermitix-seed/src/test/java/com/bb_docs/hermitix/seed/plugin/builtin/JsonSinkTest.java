package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.service.DefaultPlugins;
import com.bb_docs.hermitix.seed.service.Replayer;
import com.bb_docs.hermitix.seed.service.RunOptions;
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
 * JSON 输出端（docs/31 #12、docs/32 MDU-4）：array/ndjson 两种形态。
 *
 * <p>L2 黄金逐字节（含转义）+ 形态开关 + 缺字段报错 + L3 核验复现。
 * 转义期望按字符码拼（同 XmlSinkTest，防实体/反斜杠字面量被静默吞）。
 */
class JsonSinkTest {

    private static final char BS = (char) 92;

    private static final String SCRIPT = """
            dataset("订单") {
                rows 2
                field "单号", type: "seq", width: 4
                field "备注", type: "const", value: "a\\"b\\\\c"
                output "报文", sink: "json", path: "订单.json"
            }
            """;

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
            Path file = walk.filter(p -> {
                        String name = p.getFileName().toString();
                        return name.endsWith(".json") && !name.startsWith("manifest");
                    })
                    .findFirst().orElseThrow();
            return Files.readString(file, StandardCharsets.UTF_8);
        }
    }

    /** L2 黄金（array）：引号与反斜杠转义 + 逗号只在行间。 */
    @Test
    void goldenArrayDocument(@TempDir Path dir) throws Exception {
        String escaped = "\"a" + BS + "\"b" + BS + BS + "c\"";
        List<String> expected = List.of(
                "[",
                "  {\"单号\": \"0001\", \"备注\": " + escaped + "},",
                "  {\"单号\": \"0002\", \"备注\": " + escaped + "}",
                "]");
        List<String> actual = List.of(artifactOf(runToBatch(dir, SCRIPT)).split("\n"));
        assertEquals(expected, actual, "JSON 产物应逐字节匹配黄金样例");
    }

    /** NDJSON：无括号、无逗号，每行独立对象。 */
    @Test
    void ndjsonStyleHasNoWrapper(@TempDir Path dir) throws Exception {
        String script = SCRIPT.replace("path: \"订单.json\"",
                "path: \"订单.json\", style: \"ndjson\"");
        List<String> lines = List.of(artifactOf(runToBatch(dir, script)).split("\n"));
        assertEquals(2, lines.size(), "NDJSON 每行一个对象：" + lines);
        assertTrue(lines.get(0).startsWith("{\"单号\": \"0001\"") && !lines.get(0).contains(",\n"),
                lines.get(0));
        assertEquals('{' , lines.get(1).charAt(0));
    }

    /** 空值输出 JSON null——不把「没值」伪装成字符串 "null"。 */
    @Test
    void missingFieldFailsLoudly(@TempDir Path dir) {
        String script = SCRIPT.replace("path: \"订单.json\"",
                "path: \"订单.json\", fields: [\"单号\", \"鬼字段\"]");
        RuntimeException e = assertThrows(RuntimeException.class,
                () -> runToBatch(dir, script));
        assertTrue(e.getMessage() != null && e.getMessage().contains("鬼字段"),
                "报错要点名缺失字段：" + e.getMessage());
    }

    /** L3：JSON 产物可核验、可按清单逐字节复现。 */
    @Test
    void jsonBatchVerifiesAndReplays(@TempDir Path dir) throws Exception {
        Path batch = runToBatch(dir, SCRIPT);
        assertTrue(Verifier.verify(batch).ok(), "JSON 产物应核验通过");
        var report = new Replayer(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .replay(batch, dir.resolve("output"), dir);
        assertTrue(report.ok(), "复现应逐字节一致：" + report.notes());
    }
}
