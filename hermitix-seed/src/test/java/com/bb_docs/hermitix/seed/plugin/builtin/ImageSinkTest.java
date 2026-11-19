package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.SinkContext;
import com.bb_docs.hermitix.seed.spi.model.Value;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 图片输出端：参数校验、颜色解析、异常路径。 */
class ImageSinkTest {

    private record Ctx(Path target, Map<String, Object> options) implements SinkContext {
        @Override
        public java.nio.charset.Charset encoding() {
            return StandardCharsets.UTF_8;
        }
    }

    private static RowData row() {
        return new RowData("t", 0, 0, List.of(
                new RowData.NamedValue("no", Value.of("C0001")),
                new RowData.NamedValue("name", Value.of("张三"))));
    }

    @Test
    void writesQrCodePng(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("qr").resolve("c.png");
        ImageSink sink = new ImageSink();
        sink.open(new Ctx(out, Map.of("qr", "no", "width", 100, "height", 100)));
        sink.write(row());

        assertTrue(Files.size(out) > 0, "应产出非空 PNG");
        BufferedImage image = ImageIO.read(out.toFile());
        assertNotNull(image);
        assertEquals(100, image.getWidth());
        assertEquals(100, image.getHeight());
    }

    @Test
    void writesTextImage(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("t.png");
        ImageSink sink = new ImageSink();
        sink.open(new Ctx(out, Map.of("text", "name", "background", "EEEEEE")));
        sink.write(row());
        assertTrue(Files.size(out) > 0);
    }

    @Test
    void nestedTargetDirectoryIsCreated(@TempDir Path dir) throws Exception {
        // 每行一图的命名常带子目录（path: "qrcode/{值:x}.png"），open 时目录还不存在
        Path out = dir.resolve("deep").resolve("nested").resolve("a.png");
        ImageSink sink = new ImageSink();
        sink.open(new Ctx(out, Map.of()));
        sink.write(row());
        assertTrue(Files.isRegularFile(out), "嵌套目录应被自动创建");
    }

    /**
     * 背景色写错时必须报错，而不是静默退回白色。
     *
     * <p>{@code background: GGGGGG} 这种笔误，早先 catch NumberFormatException 后
     * 直接 return 白色——用户看到的是「我配的颜色没生效」，且没有任何提示。
     */
    @Test
    void invalidBackgroundColorIsRejected(@TempDir Path dir) {
        ImageSink sink = new ImageSink();
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> sink.open(new Ctx(dir.resolve("x.png"), Map.of("background", "GGGGGG"))));
        assertTrue(ex.getMessage().contains("GGGGGG"), "应带上用户给的值：" + ex.getMessage());
    }

    @Test
    void validHexColorsAccepted(@TempDir Path dir) {
        for (String hex : new String[] {"FFFFFF", "#000000", "FF0000", "00ff00"}) {
            ImageSink sink = new ImageSink();
            sink.open(new Ctx(dir.resolve("c.png"), Map.of("background", hex)));
            sink.write(row());
        }
    }

    /** 宽高必须是正数——否则 new BufferedImage 抛出难以定位的异常。 */
    @Test
    void nonPositiveSizeIsRejected(@TempDir Path dir) {
        for (String key : new String[] {"width", "height"}) {
            ImageSink sink = new ImageSink();
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> sink.open(new Ctx(dir.resolve("x.png"), Map.of(key, 0))), key + "=0 应报错");
            assertTrue(ex.getMessage().contains(key), ex.getMessage());

            assertThrows(IllegalArgumentException.class,
                    () -> new ImageSink().open(new Ctx(dir.resolve("y.png"), Map.of(key, -100))),
                    key + "=-100 应报错");
        }
    }

    /** 常见格式（png/jpg/gif）都能写；格式名大小写不敏感。 */
    @Test
    void commonFormatsAllWrite(@TempDir Path dir) throws Exception {
        for (String fmt : new String[] {"png", "PNG", "jpg", "jpeg", "gif"}) {
            Path out = dir.resolve("fmt-" + fmt + "." + fmt.toLowerCase());
            ImageSink sink = new ImageSink();
            sink.open(new Ctx(out, Map.of("format", fmt)));
            sink.write(row());
            assertTrue(Files.size(out) > 0, fmt + " 应能写出");
        }
    }

    @Test
    void closeIsSafeWithoutWrite(@TempDir Path dir) throws Exception {
        ImageSink sink = new ImageSink();
        sink.open(new Ctx(dir.resolve("never.png"), Map.of()));
        sink.close();   // 只开关不写，不应抛异常
        assertTrue(Files.notExists(dir.resolve("never.png")), "未写过的行不应产出文件");
    }

    @Test
    void qrWithMissingFieldDrawsBlank(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("b.png");
        ImageSink sink = new ImageSink();
        sink.open(new Ctx(out, Map.of("qr", "不存在的字段")));
        sink.write(row());   // 空内容，ZXing 也能画
        assertTrue(Files.size(out) > 0);
    }

    @Test
    void artifactsReportsTarget() {
        Path target = Path.of("x.png");
        ImageSink sink = new ImageSink();
        sink.open(new Ctx(target, Map.of()));
        assertEquals(List.of(target), sink.artifacts());
    }
}
