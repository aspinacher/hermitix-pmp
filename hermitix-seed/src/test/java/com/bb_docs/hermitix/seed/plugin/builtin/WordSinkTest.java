package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.service.DefaultPlugins;
import com.bb_docs.hermitix.seed.service.Replayer;
import com.bb_docs.hermitix.seed.service.RunOptions;
import com.bb_docs.hermitix.seed.service.RunService;
import com.bb_docs.hermitix.seed.service.Verifier;
import com.bb_docs.hermitix.seed.service.WorkspaceConfig;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Word 模板填充（docs/31 #21、docs/32 MDU-9）。
 *
 * <p>验收：占位符被真实字段值替换（正文+表格+页脚）、缺失字段报错点名、
 * 每行一份、逐字节可复现（docx 是 zip——元数据时间已固定，replay 兜底验证）。
 */
class WordSinkTest {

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

    /** 在工作区造一份模板：正文段落 + 表格单元格 + 页脚各含一个占位符。 */
    private static void makeTemplate(Path dir) throws Exception {
        try (XWPFDocument doc = new XWPFDocument()) {
            XWPFParagraph title = doc.createParagraph();
            title.createRun().setText("CONTRACT ${contractNo}");
            XWPFParagraph body = doc.createParagraph();
            body.createRun().setText("Customer ${customer} pays ${amount} CNY.");
            var table = doc.createTable(1, 1);
            table.getRow(0).getCell(0).getParagraphs().get(0)
                    .createRun().setText("Amount cell: ${amount}");
            doc.createFooter(org.apache.poi.wp.usermodel.HeaderFooterType.DEFAULT)
                .createParagraph().createRun().setText("Page footer ${customer}");
            doc.write(Files.newOutputStream(dir.resolve("合同模板.docx")));
        }
    }

    private static String textOf(Path docx) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(Files.readAllBytes(docx)));
             XWPFWordExtractor extractor = new XWPFWordExtractor(doc)) {
            return extractor.getText();
        }
    }

    /** 在批次目录（含子目录）里按文件名找产物。 */
    private static Path pdfLike(Path batchDir, String fileName) throws Exception {
        try (var walk = Files.walk(batchDir)) {
            return walk.filter(p -> p.getFileName().toString().equals(fileName))
                    .findFirst().orElseThrow();
        }
    }

    /** 正文/表格/页脚的占位符全部替换，且不残留 ${…}。 */
    @Test
    void placeholdersFilledEverywhere(@TempDir Path dir) throws Exception {
        makeTemplate(dir);
        Path batch = runToBatch(dir, """
                dataset("合同") {
                    rows 1
                    field "contractNo", type: "const", value: "C2026-001"
                    field "customer", type: "const", value: "LI LEI"
                    field "amount", type: "const", value: "1234.56"
                    output "合同", sink: "word", path: "contracts/{值:contractNo}.docx",
                        template: "合同模板.docx"
                }
                """);

        String text = textOf(pdfLike(batch, "C2026-001.docx"));
        assertTrue(text.contains("CONTRACT C2026-001"), "正文占位符应替换：" + text);
        assertTrue(text.contains("Customer LI LEI pays 1234.56 CNY."), text);
        assertTrue(text.contains("Amount cell: 1234.56"), "表格单元格应替换：" + text);
        assertTrue(text.contains("Page footer LI LEI"), "页脚应替换：" + text);
        assertFalse(text.contains("${"), "不得残留任何占位符：" + text);
    }

    /** 每行一份：两行两份，各替换各自的值。 */
    @Test
    void oneDocumentPerRow(@TempDir Path dir) throws Exception {
        makeTemplate(dir);
        Path batch = runToBatch(dir, """
                dataset("合同") {
                    rows 2
                    field "contractNo", type: "seq", prefix: "C", width: 4
                    field "customer", type: "const", value: "HAN MEIMEI"
                    field "amount", type: "const", value: "10.00"
                    output "合同", sink: "word", path: "contracts/{值:contractNo}.docx",
                        template: "合同模板.docx"
                }
                """);
        try (var walk = Files.walk(batch)) {
            List<Path> docs = walk.filter(p -> p.toString().endsWith(".docx")).toList();
            assertEquals(2, docs.size(), "每行一份：" + docs);
            assertTrue(textOf(docs.get(0)).contains("CONTRACT C0001"), "各文档替换各自的值");
        }
    }

    /** 模板占位符在本行缺字段 → 报错点名全部缺失项。 */
    @Test
    void missingFieldFailsLoudly(@TempDir Path dir) throws Exception {
        makeTemplate(dir);
        RuntimeException e = assertThrows(RuntimeException.class, () -> runToBatch(dir, """
                dataset("合同") {
                    rows 1
                    field "contractNo", type: "const", value: "C1"
                    output "合同", sink: "word", path: "c.docx",
                        template: "合同模板.docx"
                }
                """));
        assertTrue(e.getMessage() != null && e.getMessage().contains("customer")
                        && e.getMessage().contains("amount"),
                "报错要点名全部缺失字段：" + e.getMessage());
    }

    /** L3：docx 产物可核验、可复现（元数据时间固定 + replay 兜底）。 */
    @Test
    void wordArtifactsVerifyAndReplay(@TempDir Path dir) throws Exception {
        makeTemplate(dir);
        Path batch = runToBatch(dir, """
                dataset("合同") {
                    rows 1
                    field "contractNo", type: "const", value: "C1"
                    field "customer", type: "const", value: "WANG"
                    field "amount", type: "const", value: "1.00"
                    output "合同", sink: "word", path: "c.docx",
                        template: "合同模板.docx"
                }
                """);
        assertTrue(Verifier.verify(batch).ok());
        var report = new Replayer(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .replay(batch, dir.resolve("replay"), dir);
        assertTrue(report.ok(), "docx 应逐字节复现（元数据时间已固定）：" + report.notes());
    }
}
