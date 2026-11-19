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
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 回单/单页对账单输出端（docs/31 #20、docs/32 MDU-8）：**每行一单**的版式 PDF——
 * 抬头 + 字段明细表 + 防伪二维码 + 图章位 + 脚注。与「每行一文件」命名
 * （{@code path: "receipts/{值:回单号}.pdf"}）配合，一行一张回单。
 *
 * <p>参数：{@code title}（抬头，默认「电子回单」）、{@code number}（单号的字段名，
 * 显示在抬头下）、{@code fields}（进明细表的字段，默认全部）、{@code qr}（放二维码
 * 的字段名，默认不画）、{@code seal}（是否画图章位虚线圈，默认是）、
 * {@code footer}（脚注文字）、{@code font}（中文必需，同 pdf 端：单个 .ttf/.otf）。
 *
 * <p>**多行分组对账单**（一个客户多条交易合成一份）需要按行分组能力，当前引擎
 * 按行流式处理做不到——如实登记为待办（docs/32 MDU-8 注），本端先覆盖
 * 回单/单页对账单这类「一行一单」的主流形态。
 *
 * <p>确定性沿用 {@link PdfSink} 的方案：文档 /ID 由目标文件名 + 抬头派生
 * （PDFBox 默认随机 /ID 会让 replay 永远不一致，docs/28 §37）。
 */
public final class StatementPdfSink implements Sink {

    static {
        System.setProperty("java.awt.headless", "true");
    }

    private static final float MARGIN = 40f;
    private static final float PAGE_W = 595f;   // A4 竖版
    private static final float PAGE_H = 842f;

    private PDDocument document;
    private PDFont font;
    private PDFont boldFont;
    /** 无 font 参数时启用中文护栏（见 {@link #show}）。 */
    private boolean chineseGuard;
    private PDPageContentStream content;
    private Path target;
    private String title = "电子回单";
    private String numberField;
    private List<String> fields = List.of();
    private String qrField;
    private boolean seal = true;
    private String sealText = "印章";
    private String footer;
    private boolean closed;

    @Override
    public String type() {
        return "statement-pdf";
    }

    @Override
    public void open(SinkContext ctx) {
        target = ctx.target();
        Map<String, Object> options = ctx.options();
        title = options.get("title") == null ? "电子回单" : String.valueOf(options.get("title"));
        numberField = text(options.get("number"));
        qrField = text(options.get("qr"));
        footer = text(options.get("footer"));
        seal = options.get("seal") == null || Boolean.parseBoolean(String.valueOf(options.get("seal")));
        sealText = options.get("sealText") == null ? sealText : String.valueOf(options.get("sealText"));
        if (options.get("fields") instanceof List<?> list) {
            fields = list.stream().map(String::valueOf).toList();
        }
        try {
            document = new PDDocument();
            String fontPath = text(options.get("font"));
            if (fontPath != null) {
                font = loadFont(fontPath);
                boldFont = font;
            } else {
                font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
                // 默认 Helvetica 只支持拉丁字符：中文内容提前中文报错指路，
                // 不让 PDFBox 的 .notdef 英文炸弹半路炸（与 StatementGroupPdfSink
                // 同一口径，docs/19 §3；配 font 即解除本护栏）
                chineseGuard = true;
                boldFont = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            }
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            content = new PDPageContentStream(document, page);
        } catch (IOException e) {
            throw new UncheckedIOException("初始化回单 PDF 失败：" + target, e);
        }
    }

    @Override
    public void write(RowData row) {
        List<RowData.NamedValue> selected = fields.isEmpty() ? row.values()
                : row.values().stream().filter(nv -> fields.contains(nv.name())).toList();
        for (String field : fields) {
            if (row.values().stream().noneMatch(nv -> nv.name().equals(field))) {
                throw new IllegalArgumentException(
                        "statement-pdf 的 fields 引用了不存在的字段：" + field);
            }
        }
        try {
            drawTitle();
            float y = PAGE_H - 110f;
            if (numberField != null) {
                centered(boldFont, 10f, "NO. " + value(row, numberField), PAGE_H - 90f);
                y = PAGE_H - 125f;
            }
            drawDetailTable(selected, y);
            if (qrField != null) {
                drawQr(value(row, qrField));
            }
            if (seal) {
                drawSealPlaceholder();
            }
            if (footer != null) {
                centered(font, 8.5f, footer, 46f);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("绘制回单失败：" + target, e);
        }
    }

    private void drawTitle() throws IOException {
        centered(boldFont, 16f, title, PAGE_H - 60f);
        content.setLineWidth(0.8f);
        content.moveTo(MARGIN, PAGE_H - 72f);
        content.lineTo(PAGE_W - MARGIN, PAGE_H - 72f);
        content.stroke();
    }

    /** 明细表：左列字段名、右列值，行高 22，行间细线。 */
    private void drawDetailTable(List<RowData.NamedValue> rows, float y) throws IOException {
        float labelX = MARGIN + 10f;
        float valueX = MARGIN + 170f;
        float rowH = 22f;
        for (RowData.NamedValue nv : rows) {
            content.setLineWidth(0.4f);
            content.moveTo(MARGIN, y);
            content.lineTo(PAGE_W - MARGIN, y);
            content.stroke();
            content.beginText();
            content.setFont(font, 10f);
            content.newLineAtOffset(labelX, y - 15f);
            content.showText(show(nv.name()));
            content.endText();
            content.beginText();
            content.setFont(font, 10f);
            content.newLineAtOffset(valueX, y - 15f);
            content.showText(show(nv.value() == null || nv.value().asText() == null
                    ? "" : nv.value().asText()));
            content.endText();
            y -= rowH;
        }
        content.moveTo(MARGIN, y);
        content.lineTo(PAGE_W - MARGIN, y);
        content.stroke();
    }

    private void drawQr(String contentText) throws IOException {
        if (contentText == null || contentText.isBlank()) {
            return;
        }
        BitMatrix matrix;
        try {
            matrix = new QRCodeWriter().encode(contentText, BarcodeFormat.QR_CODE, 90, 90,
                    Map.of(EncodeHintType.MARGIN, 1));
        } catch (WriterException e) {
            throw new IllegalStateException("回单二维码生成失败：" + e.getMessage(), e);
        }
        float cell = 90f / matrix.getWidth();
        for (int ix = 0; ix < matrix.getWidth(); ix++) {
            for (int iy = 0; iy < matrix.getHeight(); iy++) {
                if (matrix.get(ix, iy)) {
                    // PDF y 轴向上：二维码第 0 行画在顶端
                    float x = MARGIN + ix * cell;
                    float y = 90f + 90f - (iy + 1) * cell;
                    content.addRect(x, y, cell, cell);
                    content.fill();
                }
            }
        }
    }

    /** 图章位：右下虚线圆 + 灰字（{@code sealText}，默认「印章」），给盖章/验章环节留位。 */
    private void drawSealPlaceholder() throws IOException {
        float cx = PAGE_W - 120f;
        float cy = 135f;
        float r = 45f;
        content.saveGraphicsState();
        content.setLineDashPattern(new float[]{4f, 3f}, 0);
        content.setLineWidth(0.8f);
        for (int i = 0; i < 360; i += 6) {
            double a1 = Math.toRadians(i);
            double a2 = Math.toRadians(i + 6);
            content.moveTo((float) (cx + r * Math.cos(a1)), (float) (cy + r * Math.sin(a1)));
            content.lineTo((float) (cx + r * Math.cos(a2)), (float) (cy + r * Math.sin(a2)));
            content.stroke();
        }
        content.restoreGraphicsState();
        content.beginText();
        content.setFont(font, 10f);
        content.newLineAtOffset(cx - 16f, cy - 5f);
        content.showText(show(sealText));
        content.endText();
    }

    private void centered(PDFont f, float size, String line, float y) throws IOException {
        float w = f.getStringWidth(line) / 1000f * size;
        content.beginText();
        content.setFont(f, size);
        content.newLineAtOffset((PAGE_W - w) / 2f, y);
        content.showText(show(line));
        content.endText();
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            content.close();
            Path parent = target.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            // 与 PdfSink 同款：/ID 由文件名 + 抬头派生（每行一单时文件名即回单号，
            // 恰好每张回单身份唯一），修掉 PDFBox 随机 /ID 的复现性问题
            document.setDocumentId(stableDocumentId());
            document.save(target.toFile());
            document.close();
        } catch (IOException e) {
            throw new UncheckedIOException("写回单 PDF 失败：" + target, e);
        }
    }

    private long stableDocumentId() {
        try {
            String seedText = target.getFileName().toString() + '\u0001' + title;
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(seedText.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            long id = 0;
            for (int i = 0; i < 8; i++) {
                id = (id << 8) | (digest[i] & 0xFF);
            }
            return id;
        } catch (java.security.NoSuchAlgorithmException e) {
            return 0x6805C5L;
        }
    }

    /**
     * 写文本前的中文护栏：默认 Helvetica 画不了非 ASCII 字符，PDFBox 的
     * .notdef 报错是英文原文、没有可行动信息——提前用人话指路（配 font 即解除）。
     */
    private String show(String text) {
        if (chineseGuard && text != null && text.chars().anyMatch(c -> c > 0x7F)) {
            throw new IllegalArgumentException(
                    "回单内容含非 ASCII 字符（中文抬头/字段名/图章文字），默认 Helvetica 画不了——"
                        + "请用 font 参数指定中文字体（单个 .ttf/.otf，不支持 .ttc，见 docs/19 §3）");
        }
        return text;
    }

    @Override
    public List<Path> artifacts() {
        return target == null ? List.of() : List.of(target);
    }

    private PDFont loadFont(String fontPath) {
        File file = new File(fontPath);
        if (!file.isFile()) {
            throw new IllegalArgumentException("PDF 字体文件不存在：" + fontPath
                    + "（中文输出必须指定 font，内置 Helvetica 只支持拉丁字符）");
        }
        try {
            return PDType0Font.load(document, file);
        } catch (IOException e) {
            throw new IllegalArgumentException("PDF 字体文件无法加载：" + fontPath
                    + "（只支持单个 .ttf / .otf，不支持 .ttc 字体集合）：" + e.getMessage(), e);
        }
    }

    private static String value(RowData row, String field) {
        Value v = row.value(field);
        return v == null || v.asText() == null ? "" : v.asText();
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }
}
