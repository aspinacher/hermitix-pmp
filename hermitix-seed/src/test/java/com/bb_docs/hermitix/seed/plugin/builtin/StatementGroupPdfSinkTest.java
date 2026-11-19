package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.service.DefaultPlugins;
import com.bb_docs.hermitix.seed.service.Replayer;
import com.bb_docs.hermitix.seed.service.RunOptions;
import com.bb_docs.hermitix.seed.service.RunService;
import com.bb_docs.hermitix.seed.service.Verifier;
import com.bb_docs.hermitix.seed.service.WorkspaceConfig;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.GlobalHistogramBinarizer;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 多行分组对账单（docs/31 #20 残留项）：一个客户多笔交易合成一份 PDF。
 *
 * <p>验收三件：文本可提取（抬头/组键/明细/合计/脚注）、每组分到同一文档
 * （不是每单一文档）、二维码可反解。
 */
class StatementGroupPdfSinkTest {

    private static final String SCRIPT = """
            dataset("对账单") {
                rows 6
                field "custNo", type: "const", value: "C1"
                field "amount", type: "const", value: "10.00"
                output "对账单", sink: "statement-group-pdf",
                    path: "statements.pdf",
                    groupBy: "custNo",
                    title: "STATEMENT",
                    footer: "FOR TESTING ONLY",
                    seal: false
            }
            """;

    private static Path runToBatch(Path dir, String scriptBody) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: UTF-8\n",
                StandardCharsets.UTF_8);
        Path script = dir.resolve("s.groovy");
        Files.writeString(script, scriptBody, StandardCharsets.UTF_8);
        WorkspaceConfig config = WorkspaceConfig.load(dir);
        ScriptDef def = config.apply(new ScriptLoader().load(script));
        var result = new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .run(def, new RunOptions(Map.of(), 1L, dir.resolve("output"), null,
                        LocalDateTime.now(), script.toString(), null,
                        config.defaultEncoding()));
        return result.batchDir();
    }

    private static Path findPdf(Path batchDir) throws Exception {
        try (var walk = Files.walk(batchDir)) {
            return walk.filter(p -> p.toString().endsWith(".pdf"))
                    .findFirst().orElseThrow();
        }
    }

    private static String textOf(Path pdf) throws Exception {
        try (var document = Loader.loadPDF(pdf.toFile())) {
            return new PDFTextStripper().getText(document);
        }
    }

    /** 文本可提取 + 6 行明细 + 合计（10.00 × 6 = 60.00）。 */
    @Test
    void groupStatementTextExtractable(@TempDir Path dir) throws Exception {
        Path pdf = findPdf(runToBatch(dir, SCRIPT));
        String text = textOf(pdf);
        assertTrue(text.contains("STATEMENT"), text);
        assertTrue(text.contains("C1"), "\u7ec4\u952e\u5e94\u51fa\u73b0\u5728\u62ac\u5934\uff1a" + text);
        assertTrue(text.contains("10.00"), "\u660e\u7ec6\u5e94\u51fa\u73b0\uff1a" + text);
        assertTrue(text.contains("60.00"), "\u5408\u8ba1\u5e94\u4e3a 60.00\uff0810.00 \u00d7 6\uff09\uff1a" + text);
        assertTrue(text.contains("FOR TESTING ONLY"), text);
    }

    /** 深验证：6 行数据落进同组（页数 = 组数 = 1，不是每单一文档）。 */
    @Test
    void oneGroupOneDocument(@TempDir Path dir) throws Exception {
        Path pdf = findPdf(runToBatch(dir, SCRIPT));
        try (var document = Loader.loadPDF(pdf.toFile())) {
            assertEquals(1, document.getNumberOfPages(), "6 行同组应合成一份一页的文档");
            String text = new PDFTextStripper().getText(document);
            long occurrences = text.lines().filter(l -> l.contains("10.00")).count();
            assertTrue(occurrences >= 6, "6 笔明细都应出现，实际 " + occurrences + " 处");
        }
    }

    /** 深验证：多组分成多页。 */
    @Test
    void multipleGroupsMultiplePages(@TempDir Path dir) throws Exception {
        Path pdf = findPdf(runToBatch(dir, """
                dataset("对账单") {
                    rows 4
                    field "custNo", type: "custom", generate: { f ->
                        f.rowIndex() < 2 ? "C1" : "C2"
                    }
                    field "amount", type: "const", value: "5.00"
                    output "对账单", sink: "statement-group-pdf",
                        title: "GROUP STATEMENT",
                        path: "statements.pdf",
                        groupBy: "custNo",
                        seal: false
                }
                """));
        try (var document = Loader.loadPDF(pdf.toFile())) {
            assertEquals(2, document.getNumberOfPages(), "两组应合成两份（两页）");
            String text = new PDFTextStripper().getText(document);
            assertTrue(text.contains("C1") && text.contains("C2"),
                    "两个组键都应出现：" + text);
        }
    }

    /** 深验证：防伪二维码从渲染位图反解内容一致。 */
    @Test
    void qrDecodableFromGroupStatement(@TempDir Path dir) throws Exception {
        Path pdf = findPdf(runToBatch(dir, SCRIPT));
        try (var document = Loader.loadPDF(pdf.toFile())) {
            BufferedImage image = new PDFRenderer(document).renderImage(0, 3f);
            int[] pixels = image.getRGB(0, 0, image.getWidth(), image.getHeight(),
                    null, 0, image.getWidth());
            Result result = new MultiFormatReader().decode(
                    new BinaryBitmap(new GlobalHistogramBinarizer(new RGBLuminanceSource(
                            image.getWidth(), image.getHeight(), pixels))),
                    Map.of(DecodeHintType.TRY_HARDER, true));
            assertEquals("C1", result.getText(), "二维码应按分组值反解");
        }
    }

    /** 深验证：缺 groupBy 参数应报错。 */
    @Test
    void missingGroupByFails(@TempDir Path dir) {
        RuntimeException e = org.junit.jupiter.api.Assertions.assertThrows(
                RuntimeException.class, () -> runToBatch(dir, """
                dataset("对账单") {
                    rows 1
                    field "custNo", type: "const", value: "C1"
                    output "对账单", sink: "statement-group-pdf", path: "x.pdf"
                }
                """));
        assertTrue(String.valueOf(e.getMessage()).contains("groupBy"),
                "报错要点名 groupBy：" + e.getMessage());
    }

    /** 深验证：replay 复现（/ID 派生确定性）。 */
    @Test
    void groupStatementReplays(@TempDir Path dir) throws Exception {
        Path batch = runToBatch(dir, SCRIPT);
        assertTrue(Verifier.verify(batch).ok());
        var report = new Replayer(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .replay(batch, dir.resolve("replay"), dir);
        assertTrue(report.ok(), "分组对账单应逐字节复现：" + report.notes());
    }
}
