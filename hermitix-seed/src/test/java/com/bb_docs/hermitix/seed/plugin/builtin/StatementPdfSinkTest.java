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
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 回单/单页对账单输出端（docs/31 #20、docs/32 MDU-8）。
 *
 * <p>验收三件：**文本可提取**（PDFTextStripper 抽出抬头与字段值）、**二维码可反解**
 * （PDFRenderer 渲染成位图后 ZXing 反解内容一致）、**逐字节可复现**（/ID 派生方案）。
 */
class StatementPdfSinkTest {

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

    private static Path pdfOf(Path batchDir, String fileName) throws Exception {
        try (var walk = Files.walk(batchDir)) {
            return walk.filter(p -> p.getFileName().toString().equals(fileName))
                    .findFirst().orElseThrow();
        }
    }

    /** 文本可提取 + 二维码可反解：回单的核心内容必须读得回来。 */
    @Test
    void receiptTextExtractableAndQrDecodable(@TempDir Path dir) throws Exception {
        runToBatch(dir, """
                dataset("回单") {
                    rows 1
                    field "receiptNo", type: "const", value: "R202611120001"
                    field "account", type: "const", value: "6222020200123456789"
                    field "amount", type: "const", value: "1234.56"
                    field "verifyCode", type: "const", value: "VERIFY-R202611120001"
                    output "回单", sink: "statement-pdf", path: "receipts/{值:receiptNo}.pdf",
                        title: "E-RECEIPT", number: "receiptNo", qr: "verifyCode",
                        seal: true, sealText: "SEAL", footer: "FOR TESTING ONLY"
                }
                """);

        Path pdf = pdfOf(dir, "R202611120001.pdf");
        try (var document = org.apache.pdfbox.Loader.loadPDF(pdf.toFile())) {
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(document);
            assertTrue(text.contains("E-RECEIPT"), "抬头应可提取：" + text);
            assertTrue(text.contains("NO. R202611120001"), "单号应可提取：" + text);
            assertTrue(text.contains("6222020200123456789"), "字段值应可提取：" + text);
            assertTrue(text.contains("1234.56"), "金额应可提取：" + text);

            // 二维码：渲染 3 倍分辨率后反解
            BufferedImage image = new PDFRenderer(document).renderImage(0, 3f);
            int[] pixels = image.getRGB(0, 0, image.getWidth(), image.getHeight(),
                    null, 0, image.getWidth());
            Result result = new MultiFormatReader().decode(
                    new BinaryBitmap(new GlobalHistogramBinarizer(new RGBLuminanceSource(
                            image.getWidth(), image.getHeight(), pixels))),
                    Map.of(DecodeHintType.TRY_HARDER, true));
            assertEquals("VERIFY-R202611120001", result.getText(), "防伪二维码应可反解");
        }
    }

    /** 中文抬头 + 未指定 font → 明确报错指路（内置 Helvetica 只支持拉丁）。 */
    @Test
    void chineseTitleWithoutFontFailsLoudly(@TempDir Path dir) {
        RuntimeException e = assertThrows(RuntimeException.class, () -> runToBatch(dir, """
                dataset("回单") {
                    rows 1
                    field "回单号", type: "const", value: "R1"
                    output "回单", sink: "statement-pdf", path: "r.pdf",
                        title: "电子回单"
                }
                """));
        assertTrue(e.getMessage() != null && e.getMessage().contains("font"),
                "报错要指路 font 参数：" + e.getMessage());
    }

    /** fields 引用不存在的字段 → 报错点名。 */
    @Test
    void missingFieldFails(@TempDir Path dir) {
        RuntimeException e = assertThrows(RuntimeException.class, () -> runToBatch(dir, """
                dataset("回单") {
                    rows 1
                    field "回单号", type: "const", value: "R1"
                    output "回单", sink: "statement-pdf", path: "r.pdf",
                        fields: ["鬼字段"]
                }
                """));
        assertTrue(e.getMessage() != null && e.getMessage().contains("鬼字段"), e.getMessage());
    }

    /** L3：每行一单，产物可核验、可复现（/ID 派生 + 内容确定性）。 */
    @Test
    void receiptsVerifyAndReplay(@TempDir Path dir) throws Exception {
        Path batch = runToBatch(dir, """
                dataset("回单") {
                    rows 2
                    field "receiptNo", type: "seq", prefix: "R", width: 6
                    field "amount", type: "const", value: "10.00"
                    output "回单", sink: "statement-pdf", path: "receipts/{值:receiptNo}.pdf",
                        title: "E-RECEIPT", sealText: "SEAL"
                }
                """);
        try (var walk = Files.walk(batch)) {
            List<Path> pdfs = walk.filter(p -> p.toString().endsWith(".pdf")).toList();
            assertEquals(2, pdfs.size(), "每行一单：" + pdfs);
        }
        assertTrue(Verifier.verify(batch).ok(), "回单产物应核验通过");
        var report = new Replayer(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .replay(batch, dir.resolve("replay"), dir);
        assertTrue(report.ok(), "回单应逐字节复现：" + report.notes());
    }
}
