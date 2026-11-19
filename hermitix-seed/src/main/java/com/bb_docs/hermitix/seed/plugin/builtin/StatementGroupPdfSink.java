package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.Sink;
import com.bb_docs.hermitix.seed.spi.SinkContext;
import com.bb_docs.hermitix.seed.spi.model.Value;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 多行分组对账单（docs/31 #20 残留项、docs/32 顺延项）：一个客户/账户的多笔交易
 * 合成**一份**版式 PDF——银行对账单最主流的形态。
 *
 * <p>与 {@link StatementPdfSink}（一单一文档）的区别在本类：先按 {@code groupBy}
 * 字段**缓冲**全部行，close 时按组输出——每组的文档含：抬头、账户信息、
 * 明细表（多行）、合计行、防伪二维码、图章位、脚注。
 *
 * <p>参数：{@code groupBy}（分组字段名，必填）、{@code title}、{@code columns}
 * （明细表列，默认全字段；每列 {@code 宽} 由 PDF 页宽等分）、{@code qr}（二维码字段名，
 * 默认取 groupBy 字段的值）、{@code sum}（合计哪些字段——列名列表，默认取所有
 * 能解析为数字的列）、{@code seal/}sealText{@code /}footer@{code /}font@（同回单端）。
 *
 * <p>**内存语义**：本类按设计缓冲**全量行**（分组必须看完整数据集）。这不是流式端，
 * 超大数据集会占内存——按组输出本质要求「知道每组收尾」。测试与文档均如实标注。
 *
 * <p>确定性：/ID 由「目标文件名 + 组标识」派生（PDFBox 随机 ID 会让 replay 永远红，
 * 见 docs/28 §37）；组间顺序按首次出现的行号升序（稳定可复现）。
 */
public final class StatementGroupPdfSink implements Sink {

    private Path target;
    private String groupBy;
    private String title = "客户对账单";
    private List<String> columns = List.of();
    private String qrField;
    private List<String> sumColumns = List.of();
    private String footer;
    private boolean seal = true;
    private String sealText = "印章";
    private PDFont font;
    private PDFont boldFont;
    /** 无 font 参数时启用中文护栏（见 {@link #show}）。 */
    private boolean chineseGuard;

    /** 分组缓冲：组键 → 行列表（LinkedHashMap 保序）。 */
    private final Map<String, List<RowData>> groups = new LinkedHashMap<>();
    private boolean closed;

    @Override
    public String type() {
        return "statement-group-pdf";
    }

    @Override
    public void open(SinkContext ctx) {
        target = ctx.target();
        Map<String, Object> options = ctx.options();
        groupBy = text(options.get("groupBy"));
        if (groupBy == null || groupBy.isBlank()) {
            throw new IllegalArgumentException(
                    "statement-group-pdf 缺少 groupBy（按哪个字段分组成对账单）");
        }
        title = options.get("title") == null ? "客户对账单" : String.valueOf(options.get("title"));
        qrField = text(options.get("qr"));
        footer = text(options.get("footer"));
        seal = options.get("seal") == null
                || Boolean.parseBoolean(String.valueOf(options.get("seal")));
        sealText = options.get("sealText") == null ? "SEAL" : String.valueOf(options.get("sealText"));
        if (options.get("columns") instanceof List<?> list) {
            columns = list.stream().map(String::valueOf).toList();
        }
        if (options.get("sum") instanceof List<?> list) {
            sumColumns = list.stream().map(String::valueOf).toList();
        }
        try {
            PDDocument probe = new PDDocument();
            String fontPath = text(options.get("font"));
            if (fontPath != null) {
                font = loadFont(probe, fontPath);
                boldFont = font;
            } else {
                // 默认 Helvetica：只支持拉丁字符（ASCII）。中文内容会得到
                // **中文报错指路**而不是 .notdef 炸弹——与 StatementPdfSink 同一口径
                // （docs/19 §3：Windows 的 SimSun 是 .ttc，本机验证用的 simhei.ttf
                // 不可再分发，故不随包内置）。银行中文场景配 font 即可。
                font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
                boldFont = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
                chineseGuard = true;   // 让 showText 前做中文检测（见 #show）
            }
            probe.close();
        } catch (IOException e) {
            throw new UncheckedIOException("初始化 PDF 字体失败", e);
        }
    }

    /**
     * 默认字体的中文护栏：写文本前先探测，中文字符直接报中文指路
     * （PDFBox 的 .notdef 报错是英文原文、没有可行动信息）。
     * 只有无 font 参数时才启用——配了 font 说明用户已自行解决。
     */
    private String show(String text, boolean bold) throws IOException {
        if (chineseGuard && text.chars().anyMatch(c -> c > 0x7F)) {
            throw new IllegalArgumentException(
                    "文本含非 ASCII 字符（如中文列名/金额），默认 Helvetica 画不了——"
                        + "请用 font 参数指定中文字体（单个 .ttf/.otf，不支持 .ttc；"
                        + "见 docs/19 §3）");
        }
        return text;
    }

    @Override
    public void write(RowData row) {
        Value key = row.value(groupBy);
        if (key == null) {
            throw new IllegalArgumentException(
                    "statement-group-pdf 的 groupBy 字段在数据里不存在：" + groupBy);
        }
        groups.computeIfAbsent(key.asText() == null ? "" : key.asText(), k -> new ArrayList<>())
                .add(row);
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try (PDDocument document = new PDDocument()) {
            // 组间顺序 = 首次出现的行号升序（LinkedHashMap 保序 + 每行追加）
            for (Map.Entry<String, List<RowData>> group : groups.entrySet()) {
                renderGroup(document, group.getKey(), group.getValue());
            }
            Path parent = target.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            document.setDocumentId(stableDocumentId());
            document.save(target.toFile());
        } catch (IOException e) {
            throw new UncheckedIOException("写分组对账单失败：" + target, e);
        }
    }

    /** 渲染一组：标题/账户信息/明细表/合计/二维码/图章/脚注。 */
    private void renderGroup(PDDocument document, String key, List<RowData> rows) throws IOException {
        PDPage page = new PDPage(PDRectangle.A4);
        document.addPage(page);
        try (PDPageContentStream content = new PDPageContentStream(document, page)) {
            float pageWidth = page.getMediaBox().getWidth();
            float y = page.getMediaBox().getHeight() - 60f;

            centered(content, font, 16f, title, pageWidth, y);
            y -= 20f;
            centered(content, font, 10f, groupBy + ": " + key, pageWidth, y);
            y -= 14f;
            line(content, pageWidth, y);
            y -= 20f;

            List<String> cols = columns.isEmpty() ? fieldNames(rows.get(0)) : columns;
            List<String> sumCols = sumColumns.isEmpty() ? numericColumns(rows, cols) : sumColumns;

            // 明细表头（统一用常规 font：列名可能是中文，Helvetica-Bold 画不了；
            // 需要粗体视觉效果时配 font 参数，粗体会自动与常规一致）
            float[] widths = columnWidths(cols.size(), pageWidth);
            float x = 40f;
            for (int i = 0; i < cols.size(); i++) {
                content.beginText();
                content.setFont(font, 9f);
                content.newLineAtOffset(x + 2f, y);
                content.showText(show(cols.get(i), false));
                content.endText();
                x += widths[i];
            }
            y -= 6f;
            line(content, pageWidth, y);
            y -= 14f;

            // 明细行
            for (RowData row : rows) {
                x = 40f;
                for (int i = 0; i < cols.size(); i++) {
                    String cell = cellText(row, cols.get(i));
                    content.beginText();
                    content.setFont(font, 9f);
                    content.newLineAtOffset(x + 2f, y);
                    content.showText(show(truncate(cell, widths[i], font, 9f), false));
                    content.endText();
                    x += widths[i];
                }
                y -= 14f;
            }
            line(content, pageWidth, y);
            y -= 14f;

            // 合计行（用常规 font——「合计」二字中文会塞不进 Helvetica-Bold；
            // 粗体只给表头，且表头是列名，用户自选 ASCII/配 font）
            x = 40f;
            for (int i = 0; i < cols.size(); i++) {
                if (sumCols.contains(cols.get(i))) {
                    String total = sumText(rows, cols.get(i));
                    content.beginText();
                    content.setFont(font, 9f);
                    content.newLineAtOffset(x + 2f, y);
                    content.showText(show(cols.get(i) + " total: " + total, false));
                    content.endText();
                }
                x += widths[i];
            }
            y -= 20f;

            if (footer != null) {
                centered(content, font, 8.5f, footer, pageWidth, 46f);
            }
            if (seal) {
                drawSealPlaceholder(content, pageWidth, page.getMediaBox().getHeight());
            }
            String qrContent = qrField != null ? cellText(rows.get(0), qrField) : key;
            drawQr(content, qrContent, 40f, 70f);
        }
    }

    private void centered(PDPageContentStream content, PDFont f, float size, String line,
                          float pageWidth, float y) throws IOException {
        float w = f.getStringWidth(line) / 1000f * size;
        content.beginText();
        content.setFont(f, size);
        content.newLineAtOffset((pageWidth - w) / 2f, y);
        content.showText(show(line, false));
        content.endText();
    }

    private void line(PDPageContentStream content, float pageWidth, float y) throws IOException {
        content.setLineWidth(0.5f);
        content.moveTo(40f, y);
        content.lineTo(pageWidth - 40f, y);
        content.stroke();
    }

    private float[] columnWidths(int count, float pageWidth) {
        float usable = pageWidth - 80f;
        float[] widths = new float[count];
        java.util.Arrays.fill(widths, usable / count);
        return widths;
    }

    private void drawQr(PDPageContentStream content, String contentText, float x0, float y0)
            throws IOException {
        if (contentText == null || contentText.isBlank()) {
            return;
        }
        com.google.zxing.common.BitMatrix matrix;
        try {
            matrix = new com.google.zxing.qrcode.QRCodeWriter().encode(contentText,
                    com.google.zxing.BarcodeFormat.QR_CODE, 90, 90,
                    Map.of(com.google.zxing.EncodeHintType.MARGIN, 1));
        } catch (com.google.zxing.WriterException e) {
            throw new IllegalStateException("分组对账单二维码生成失败：" + e.getMessage(), e);
        }
        float cell = 90f / matrix.getWidth();
        for (int ix = 0; ix < matrix.getWidth(); ix++) {
            for (int iy = 0; iy < matrix.getHeight(); iy++) {
                if (matrix.get(ix, iy)) {
                    float x = x0 + ix * cell;
                    float y = y0 + 90f - (iy + 1) * cell;
                    content.addRect(x, y, cell, cell);
                    content.fill();
                }
            }
        }
    }

    private void drawSealPlaceholder(PDPageContentStream content, float pageWidth, float pageHeight)
            throws IOException {
        float cx = pageWidth - 120f;
        float cy = 135f;
        float r = 45f;
        content.setLineDashPattern(new float[]{4f, 3f}, 0);
        content.setLineWidth(0.8f);
        for (int i = 0; i < 360; i += 6) {
            double a1 = Math.toRadians(i);
            double a2 = Math.toRadians(i + 6);
            content.moveTo((float) (cx + r * Math.cos(a1)), (float) (cy + r * Math.sin(a1)));
            content.lineTo((float) (cx + r * Math.cos(a2)), (float) (cy + r * Math.sin(a2)));
            content.stroke();
        }
        content.setLineDashPattern(new float[]{}, 0);
        content.beginText();
        content.setFont(font, 10f);
        content.newLineAtOffset(cx - 16f, cy - 5f);
        content.showText(show(sealText, false));
        content.endText();
    }

    private static List<String> fieldNames(RowData row) {
        List<String> names = new ArrayList<>();
        for (RowData.NamedValue nv : row.values()) {
            names.add(nv.name());
        }
        return names;
    }

    private static String cellText(RowData row, String field) {
        Value v = row.value(field);
        return v == null || v.asText() == null ? "" : v.asText();
    }

    /** 能解析为数字的列才合计（否则「日期合计」毫无意义）。 */
    private static List<String> numericColumns(List<RowData> rows, List<String> cols) {
        List<String> out = new ArrayList<>();
        for (String col : cols) {
            boolean numeric = true;
            for (RowData row : rows) {
                String text = cellText(row, col);
                if (!text.isBlank()) {
                    try {
                        new java.math.BigDecimal(text);
                    } catch (NumberFormatException e) {
                        numeric = false;
                        break;
                    }
                }
            }
            if (numeric) {
                out.add(col);
            }
        }
        return out;
    }

    private static String sumText(List<RowData> rows, String field) {
        java.math.BigDecimal total = java.math.BigDecimal.ZERO;
        boolean any = false;
        for (RowData row : rows) {
            String text = cellText(row, field);
            if (!text.isBlank()) {
                total = total.add(new java.math.BigDecimal(text));
                any = true;
            }
        }
        return any ? total.toPlainString() : "0";
    }

    private String truncate(String text, float width, PDFont f, float size) {
        try {
            float limit = (width - 4f) * 1000f / size;
            float w = f.getStringWidth(text);
            if (w <= limit) {
                return text;
            }
            StringBuilder sb = new StringBuilder(text);
            while (sb.length() > 1 && f.getStringWidth(sb + "…") > limit) {
                sb.deleteCharAt(sb.length() - 1);
            }
            return sb + "…";
        } catch (IOException e) {
            return text;
        }
    }

    private long stableDocumentId() {
        try {
            String seedText = target.getFileName().toString();
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(seedText.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            long id = 0;
            for (int i = 0; i < 8; i++) {
                id = (id << 8) | (digest[i] & 0xFF);
            }
            return id;
        } catch (java.security.NoSuchAlgorithmException e) {
            return 0x6806C6L;
        }
    }

    private PDFont loadFont(PDDocument document, String fontPath) {
        File file = new File(fontPath);
        if (!file.isFile()) {
            throw new IllegalArgumentException("PDF 字体文件不存在：" + fontPath);
        }
        try {
            return PDType0Font.load(document, file);
        } catch (IOException e) {
            throw new IllegalArgumentException("PDF 字体文件无法加载：" + fontPath + "：" + e.getMessage());
        }
    }

    @Override
    public List<Path> artifacts() {
        return target == null ? List.of() : List.of(target);
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }
}