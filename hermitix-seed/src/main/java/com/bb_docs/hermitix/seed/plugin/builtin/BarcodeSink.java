package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.Sink;
import com.bb_docs.hermitix.seed.spi.SinkContext;
import com.bb_docs.hermitix.seed.spi.model.Value;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

/**
 * 一维条码输出端（docs/31 #23、docs/32 MDU-6）：票据/凭证号的条码图。
 *
 * <p>参数：{@code format}（一维码制：{@code CODE_128}(默认)/{@code CODE_39}/
 * {@code EAN_13}/{@code EAN_8}/{@code ITF}/{@code UPC_A}——二维请用 image 端的
 * {@code qr}，本端会点名指路）、{@code bar}（条码内容的字段名，必填）、
 * {@code width}/{@code height}（默认 200×80）、{@code format} 与图片格式同名冲突——
 * 码制叫 {@code symbology}，图片格式沿用 {@code format}（默认 png）、
 * {@code caption}（是否在条码下方绘制人读文本，默认绘，内容即条码内容）。
 *
 * <p>多与「每行一图」命名（{@code path: "barcode/{值:凭证号}.png"}）配合。
 * 与 {@link ImageSink} 同款边界：内容为空画占位叉（整批不因单行空值而失败）；
 * 码制拒绝内容（如 EAN_13 非数字）时报中文并带上内容——那是唯一能定位的信息。
 */
public final class BarcodeSink implements Sink {

    static {
        System.setProperty("java.awt.headless", "true");
    }

    /** 支持的一维码制（白名单在先，2D 格式点名指路 image 端）。 */
    private static final Set<String> SYMBOLOGIES = Set.of(
            "CODE_128", "CODE_39", "EAN_13", "EAN_8", "ITF", "UPC_A");

    private Path target;
    private String symbology = "CODE_128";
    private String barField;
    private String textField;
    private boolean caption = true;
    private int width = 200;
    private int height = 80;
    private String format = "png";

    @Override
    public String type() {
        return "barcode";
    }

    @Override
    public void open(SinkContext ctx) {
        target = ctx.target();
        Map<String, Object> options = ctx.options();
        symbology = String.valueOf(options.getOrDefault("symbology", "CODE_128")).toUpperCase();
        if (!SYMBOLOGIES.contains(symbology)) {
            throw new IllegalArgumentException("不支持的条码码制：" + symbology
                    + "（支持：" + SYMBOLOGIES + "；二维码请用 image 输出端的 qr 参数）");
        }
        barField = text(options.get("bar"));
        if (barField == null || barField.isBlank()) {
            throw new IllegalArgumentException("barcode 输出缺少 bar 参数（条码内容取自哪个字段）");
        }
        textField = text(options.get("text"));
        caption = options.get("caption") == null
                || Boolean.parseBoolean(String.valueOf(options.get("caption")));
        width = positive(options.get("width"), "width", 200);
        height = positive(options.get("height"), "height", 80);
        format = String.valueOf(options.getOrDefault("format", "png")).toLowerCase();
    }

    @Override
    public void write(RowData row) {
        String content = value(row, barField);
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            if (content == null || content.isBlank()) {
                // 与 ImageSink 同款占位叉：整批不因单行空值而失败，命名仍成立
                graphics.setColor(Color.LIGHT_GRAY);
                graphics.drawLine(0, 0, width - 1, height - 1);
                graphics.drawLine(0, height - 1, width - 1, 0);
            } else {
                drawBars(graphics, content);
                String captionText = textField != null ? value(row, textField) : content;
                if (caption && captionText != null && !captionText.isBlank()) {
                    drawCaption(graphics, captionText);
                }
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
            throw new UncheckedIOException("写条码图片失败：" + target, e);
        }
    }

    /** 画条：一维 BitMatrix 只有横向有意义，纵向拉满可用高度。 */
    private void drawBars(Graphics2D graphics, String content) {
        BitMatrix matrix;
        try {
            matrix = new MultiFormatWriter().encode(content, BarcodeFormat.valueOf(symbology),
                    width, height, Map.of(EncodeHintType.MARGIN, 2));
        } catch (WriterException | IllegalArgumentException e) {
            // 码制拒绝内容（如 EAN_13 非数字）抛的是 IllegalArgumentException 而非
            // WriterException——实测不接住它，报错里就没有码制与内容，用户无从定位
            throw new IllegalStateException("生成条码失败（" + symbology + "，内容「" + content
                    + "」）：" + e.getMessage() + "——多为码制对内容的约束（如 EAN_13 要 12/13 位数字）",
                    e);
        }
        graphics.setColor(Color.BLACK);
        for (int x = 0; x < matrix.getWidth(); x++) {
            for (int y = 0; y < matrix.getHeight(); y++) {
                if (matrix.get(x, y)) {
                    graphics.fillRect(x, y, 1, 1);
                }
            }
        }
    }

    private void drawCaption(Graphics2D graphics, String text) {
        graphics.setColor(Color.BLACK);
        graphics.setFont(new Font(Font.MONOSPACED, Font.PLAIN, Math.max(10, height / 5)));
        int textWidth = graphics.getFontMetrics().stringWidth(text);
        if (textWidth > width - 4) {
            return;   // 装不下就不画：截断的人读文本比没有更害人
        }
        graphics.drawString(text, Math.max(2, (width - textWidth) / 2), height - 4);
    }

    @Override
    public void close() {
    }

    @Override
    public java.util.List<Path> artifacts() {
        return target == null ? java.util.List.of() : java.util.List.of(target);
    }

    private static int positive(Object v, String name, int def) {
        if (v == null) {
            return def;
        }
        int n = v instanceof Number m ? m.intValue() : Integer.parseInt(String.valueOf(v).trim());
        if (n <= 0) {
            throw new IllegalArgumentException("条码 " + name + " 必须是正整数，当前为 " + n);
        }
        return n;
    }

    private static String value(RowData row, String field) {
        Value value = row.value(field);
        return value == null || value.asText() == null ? "" : value.asText();
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }
}
