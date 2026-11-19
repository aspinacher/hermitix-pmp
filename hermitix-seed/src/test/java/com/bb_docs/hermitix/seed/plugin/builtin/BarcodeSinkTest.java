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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 一维条码输出端（docs/31 #23、docs/32 MDU-6）。
 *
 * <p>核心断言不是「图片长什么样」，而是**解码回读**：生成的 PNG 用 ZXing 反解，
 * 内容必须与编码内容一致——条码是给机器读的，能读对才算成立。
 * L3 照常核验 + 复现（PNG 逐字节确定性有 docs/28 §37 的先例兜底）。
 */
class BarcodeSinkTest {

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

    private static Path pngOf(Path batchDir, String fileName) throws Exception {
        try (var walk = Files.walk(batchDir)) {
            return walk.filter(p -> p.getFileName().toString().equals(fileName))
                    .findFirst().orElseThrow();
        }
    }

    /** 解码回读：PNG → 位图 → ZXing 反解，内容必须一致。 */
    private static String decode(Path png) throws Exception {
        BufferedImage image = ImageIO.read(png.toFile());
        assertNotNull(image, "应能读回 PNG：" + png);
        int[] pixels = image.getRGB(0, 0, image.getWidth(), image.getHeight(),
                null, 0, image.getWidth());
        Result result = new MultiFormatReader().decode(
                new BinaryBitmap(new GlobalHistogramBinarizer(new RGBLuminanceSource(
                        image.getWidth(), image.getHeight(), pixels))),
                Map.of(DecodeHintType.PURE_BARCODE, true, DecodeHintType.TRY_HARDER, true));
        return result.getText();
    }

    /** CODE_128 编码后必须能反解出原文——条码是给机器读的。 */
    @Test
    void code128RoundTripDecodable(@TempDir Path dir) throws Exception {
        runToBatch(dir, """
                dataset("凭证") {
                    rows 1
                    field "凭证号", type: "const", value: "ABC12345"
                    output "条码", sink: "barcode", path: "凭证条码.png",
                        bar: "凭证号", width: 240, height: 96
                }
                """);
        assertEquals("ABC12345", decode(pngOf(dir, "凭证条码.png")));
    }

    /** 码制白名单：2D 格式点名指路 image 端的 qr。 */
    @Test
    void invalidSymbologyPointsToImageQr(@TempDir Path dir) {
        RuntimeException e = assertThrows(RuntimeException.class, () -> runToBatch(dir, """
                dataset("凭证") {
                    rows 1
                    field "凭证号", type: "const", value: "ABC12345"
                    output "条码", sink: "barcode", path: "凭证条码.png",
                        bar: "凭证号", symbology: "QR_CODE"
                }
                """));
        assertTrue(e.getMessage() != null && e.getMessage().contains("image"),
                "要指路 image 端：" + e.getMessage());
    }

    /** EAN_13 拒绝非数字内容：报中文并带上内容——那是唯一能定位的信息。 */
    @Test
    void ean13RejectsNonDigits(@TempDir Path dir) {
        RuntimeException e = assertThrows(RuntimeException.class, () -> runToBatch(dir, """
                dataset("凭证") {
                    rows 1
                    field "凭证号", type: "const", value: "ABC"
                    output "条码", sink: "barcode", path: "凭证条码.png",
                        bar: "凭证号", symbology: "EAN_13"
                }
                """));
        assertTrue(e.getMessage() != null && e.getMessage().contains("EAN_13")
                        && e.getMessage().contains("ABC"),
                "报错要带码制与内容：" + e.getMessage());
    }

    /** 空内容画占位叉：整批不因单行空值失败，文件照常产出。 */
    @Test
    void blankContentStillProducesFile(@TempDir Path dir) throws Exception {
        runToBatch(dir, """
                dataset("凭证") {
                    rows 1
                    field "凭证号", type: "const", value: ""
                    output "条码", sink: "barcode", path: "空条码.png", bar: "凭证号"
                }
                """);
        assertTrue(Files.exists(pngOf(dir, "空条码.png")), "空内容也应产出占位图");
    }

    /** L3：每行一图的条码产物可核验、可复现。 */
    @Test
    void barcodeBatchVerifiesAndReplays(@TempDir Path dir) throws Exception {
        Path batch = runToBatch(dir, """
                dataset("凭证") {
                    rows 2
                    field "凭证号", type: "seq", width: 6
                    output "条码", sink: "barcode", path: "barcode/{值:凭证号}.png",
                        bar: "凭证号"
                }
                """);
        try (var walk = Files.walk(batch)) {
            List<Path> pngs = walk.filter(p -> p.toString().endsWith(".png")).toList();
            assertEquals(2, pngs.size(), "每行一图：" + pngs);
        }
        assertTrue(Verifier.verify(batch).ok(), "条码产物应核验通过");
        var report = new Replayer(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .replay(batch, dir.resolve("replay"), dir);
        assertTrue(report.ok(), "复现应逐字节一致：" + report.notes());
    }
}
