package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.Sink;
import com.bb_docs.hermitix.seed.spi.SinkContext;
import com.bb_docs.hermitix.seed.spi.model.Value;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * 图片输出端（见 docs/19 §4）：生成占位图 / 二维码 / 水印。
 *
 * <p>参数：{@code width}/{@code height}（默认 200×200）、{@code format}（{@code png}/{@code jpg}，
 * 默认 png）、{@code background}（十六进制，默认 FFFFFF）、{@code qr}（放入二维码的字段名）、
 * {@code text}（绘制在图片上的字段名）、{@code watermark}（水印文字）。
 *
 * <p>多与「每行一图」命名（{@code path: "qrcode/{值:客户号}.png"}）配合使用。
 */
public final class ImageSink implements Sink {

    static {
        System.setProperty("java.awt.headless", "true");
    }

    private Path target;
    private int width = 200;
    private int height = 200;
    private String format = "png";
    private Color background = Color.WHITE;
    private String qrField;
    private String textField;
    private String watermark;

    @Override
    public String type() {
        return "image";
    }

    @Override
    public void open(SinkContext ctx) {
        target = ctx.target();
        Map<String, Object> options = ctx.options();
        width = positive(options.get("width"), "width", 200);
        height = positive(options.get("height"), "height", 200);
        format = String.valueOf(options.getOrDefault("format", "png")).toLowerCase();
        background = parseColor(options.get("background"));
        qrField = text(options.get("qr"));
        textField = text(options.get("text"));
        watermark = text(options.get("watermark"));
    }

    /** 宽高必须是正数：否则 {@code new BufferedImage} 抛难以定位的异常（如负数时直接崩）。 */
    private static int positive(Object v, String name, int def) {
        if (v == null) {
            return def;
        }
        int n = v instanceof Number m ? m.intValue() : Integer.parseInt(String.valueOf(v).trim());
        if (n <= 0) {
            throw new IllegalArgumentException("图片 " + name + " 必须是正整数，当前为 " + n);
        }
        return n;
    }

    @Override
    public void write(RowData row) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.setColor(background);
            graphics.fillRect(0, 0, width, height);
            if (qrField != null) {
                drawQr(graphics, value(row, qrField));
            }
            if (textField != null) {
                drawCenteredText(graphics, value(row, textField));
            }
            if (watermark != null) {
                drawWatermark(graphics);
            }
        } finally {
            graphics.dispose();
        }
        try {
            Path parent = target.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            if (!ImageIO.write(image, format, target.toFile())) {
                throw new IllegalArgumentException("不支持的图片格式：" + format);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("写图片失败：" + target, e);
        }
    }

    @Override
    public void close() {
    }

    @Override
    public java.util.List<Path> artifacts() {
        return target == null ? java.util.List.of() : java.util.List.of(target);
    }

    private void drawQr(Graphics2D graphics, String content) {
        if (content == null || content.isBlank()) {
            // ZXing 遇到空内容抛「Found empty contents」；这里画个占位叉，让每行一图的命名仍然成立
            graphics.setColor(Color.LIGHT_GRAY);
            graphics.drawLine(0, 0, width - 1, height - 1);
            graphics.drawLine(0, height - 1, width - 1, 0);
            return;
        }
        try {
            BitMatrix matrix = new QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, width, height,
                    Map.of(EncodeHintType.MARGIN, 1));
            graphics.setColor(Color.BLACK);
            for (int y = 0; y < matrix.getHeight(); y++) {
                for (int x = 0; x < matrix.getWidth(); x++) {
                    if (matrix.get(x, y)) {
                        graphics.fillRect(x, y, 1, 1);
                    }
                }
            }
        } catch (WriterException e) {
            throw new IllegalStateException("生成二维码失败：" + e.getMessage(), e);
        }
    }

    private void drawCenteredText(Graphics2D graphics, String content) {
        graphics.setColor(Color.BLACK);
        graphics.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, Math.max(10, height / 12)));
        int textWidth = graphics.getFontMetrics().stringWidth(content);
        graphics.drawString(content, Math.max(2, (width - textWidth) / 2), (int) (height * 0.82));
    }

    private void drawWatermark(Graphics2D graphics) {
        graphics.setColor(new Color(0, 0, 0, 40));
        graphics.setFont(new Font(Font.SANS_SERIF, Font.BOLD, Math.max(12, height / 6)));
        graphics.drawString(watermark, 6, height - 6);
    }

    private static String value(RowData row, String field) {
        Value value = row.value(field);
        return value == null || value.asText() == null ? "" : value.asText();
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    /**
     * 解析十六进制背景色；写错就报错，不静默退回白色。
     *
     * <p>早先 catch NumberFormatException 后 return 白色——用户配了 {@code background: GGGGGG}
     * 这种笔误，看到的是「我配的颜色没生效」，且没有任何提示。
     */
    private static Color parseColor(Object v) {
        if (v == null) {
            return Color.WHITE;
        }
        String hex = String.valueOf(v).trim().replace("#", "");
        if (hex.length() != 6 || !hex.matches("[0-9a-fA-F]{6}")) {
            throw new IllegalArgumentException("background 必须是 6 位十六进制颜色（如 FFFFFF），当前为 ["
                    + String.valueOf(v).trim() + "]");
        }
        try {
            return new Color(Integer.parseInt(hex, 16));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("background 无法解析：" + v, e);
        }
    }
}
