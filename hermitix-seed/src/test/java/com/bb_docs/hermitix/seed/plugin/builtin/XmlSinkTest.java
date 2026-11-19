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
 * XML 输出端（docs/31 #11、docs/32 MDU-3）。
 *
 * <p>L2 黄金产物逐字节断言 + 边界（fields 选取/缺字段/非法元素名）+ L3 核验复现。
 * 黄金里的转义实体全部按**字符码**拼（38 = '&'）——本测试的断言文本本身就是
 * 「转义后的样子」，直接写实体字面量会被静默吞掉（CLAUDE.md 坑 14 同款，
 * XmlSink.escape 的注释记录了这次实踩）。
 */
class XmlSinkTest {

    /** 转义实体：< > & 的期望形态，按码拼。 */
    private static final String LT = "" + (char) 38 + "lt;";
    private static final String GT = "" + (char) 38 + "gt;";
    private static final String AMP = "" + (char) 38 + "amp;";

    private static final String SCRIPT = """
            dataset("订单") {
                rows 2
                field "单号", type: "seq", width: 4
                field "备注", type: "const", value: "a<b>&c"
                output "报文", sink: "xml", path: "订单.xml"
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
            Path file = walk.filter(p -> p.getFileName().toString().endsWith(".xml"))
                    .findFirst().orElseThrow();
            return Files.readString(file, StandardCharsets.UTF_8);
        }
    }

    /** L2 黄金：声明头 + 根元素 + 逐行记录 + 文本转义，逐字节断言。 */
    @Test
    void goldenXmlDocument(@TempDir Path dir) throws Exception {
        String content = artifactOf(runToBatch(dir, SCRIPT));

        String escaped = "a" + LT + "b" + GT + AMP + "c";
        List<String> expected = List.of(
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>",
                "<data>",
                "  <record><单号>0001</单号><备注>" + escaped + "</备注></record>",
                "  <record><单号>0002</单号><备注>" + escaped + "</备注></record>",
                "</data>");
        List<String> actual = List.of(content.split("\n"));
        assertEquals(expected, actual, "XML 产物应逐字节匹配黄金样例");
    }

    /** 自定义根/记录元素与 fields 选取；声明头可关。 */
    @Test
    void customRootRecordAndFieldSelection(@TempDir Path dir) throws Exception {
        String script = """
                dataset("订单") {
                    rows 1
                    field "单号", type: "seq", width: 4
                    field "备注", type: "const", value: "x"
                    output "报文", sink: "xml", path: "订单.xml",
                        root: "订单列表", record: "订单", declaration: false,
                        fields: ["单号"]
                }
                """;
        List<String> lines = List.of(artifactOf(runToBatch(dir, script)).split("\n"));
        assertEquals(3, lines.size(), "无声明头：根 + 记录 + 收尾：" + lines);
        assertEquals("<订单列表>", lines.get(0));
        assertEquals("  <订单><单号>0001</单号></订单>", lines.get(1), "fields 只留单号");
        assertEquals("</订单列表>", lines.get(2));
    }

    /** fields 引用了不存在的字段 → 必须报错点名，而不是静默少一列。 */
    @Test
    void fieldsReferencingMissingFieldFails(@TempDir Path dir) {
        String script = SCRIPT.replace("path: \"订单.xml\"",
                "path: \"订单.xml\", fields: [\"单号\", \"鬼字段\"]");
        RuntimeException e = assertThrows(RuntimeException.class,
                () -> runToBatch(dir, script));
        assertTrue(e.getMessage() != null && e.getMessage().contains("鬼字段"),
                "报错要点名缺失字段：" + e.getMessage());
    }

    /** 非法元素名（字段名含空白）在产出前报错，不让下游解析器替我们发现。 */
    @Test
    void invalidElementNameFails(@TempDir Path dir) {
        String script = """
                dataset("订单") {
                    rows 1
                    field "单 号", type: "seq", width: 4
                    output "报文", sink: "xml", path: "订单.xml"
                }
                """;
        RuntimeException e = assertThrows(RuntimeException.class,
                () -> runToBatch(dir, script));
        assertTrue(e.getMessage() != null && e.getMessage().contains("单 号"),
                "报错要点名坏字段名：" + e.getMessage());
    }

    /** L3：XML 产物可核验、可按清单逐字节复现。 */
    @Test
    void xmlBatchVerifiesAndReplays(@TempDir Path dir) throws Exception {
        Path batch = runToBatch(dir, SCRIPT);
        assertTrue(Verifier.verify(batch).ok(), "XML 产物应核验通过");
        var report = new Replayer(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .replay(batch, dir.resolve("output"), dir);
        assertTrue(report.ok(), "复现应逐字节一致：" + report.notes());
    }
}
