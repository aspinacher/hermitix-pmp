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
import java.util.List;
import java.util.Map;

/**
 * PDF 输出端（见 docs/19 §3）：PDFBox 逐行排版，**自动分页**。
 *
 * <p>参数：{@code font}（**中文必须指定单个 .ttf/.otf 字体文件路径**，否则用内置
 * Helvetica，仅支持拉丁字符；注意**不支持 .ttc 字体集合**，Windows 的 SimSun /
 * 微软雅黑都是 .ttc，请用 SimHei 等单字体）、{@code title}（标题）、
 * {@code fontSize}（默认 10）、{@code columns}（要输出的字段，默认取首行的字段名）。
 */
public final class PdfSink implements Sink {

    private static final float MARGIN = 40f;

    private PDDocument document;
    private PDFont font;
    private PDPageContentStream content;
    private Path target;
    private float y;
    private float fontSize = 10f;
    private float lineHeight = 14f;
    private String title;
    private List<String> columns;
    private boolean closed;

    @Override
    public String type() {
        return "pdf";
    }

    @Override
    public void open(SinkContext ctx) {
        target = ctx.target();
        Map<String, Object> options = ctx.options();
        fontSize = floatOr(options.get("fontSize"), 10f);
        lineHeight = fontSize * 1.4f;
        title = text(options.get("title"));
        columns = stringList(options.get("columns"));

        try {
            document = new PDDocument();
            String fontPath = text(options.get("font"));
            font = fontPath != null ? loadChineseFont(fontPath)
                    : new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            newPage();
            if (title != null) {
                draw(title);
                y -= lineHeight * 0.5f;
            }
        } catch (IOException e) {
            throw new UncheckedIOException("初始化 PDF 失败：" + target, e);
        }
    }

    @Override
    public void write(RowData row) {
        if (columns == null) {
            columns = row.values().stream().map(RowData.NamedValue::name).toList();
        }
        List<String> cells = new ArrayList<>(columns.size());
        for (String name : columns) {
            Value value = row.value(name);
            cells.add(value == null || value.asText() == null ? "" : value.asText());
        }
        draw(String.join("  ", cells));
    }

    /**
     * 落盘并释放资源；**幂等**（重复调用不抛异常）。
     *
     * <p>早先没有任何保护：第二次 close 会对已 close 的 content / document 再 close 一次，
     * 直接抛异常。实际路径上这并不罕见——分页时 {@link #draw} 已经 close 过 content 一次，
     * 出错重试或双端调用叠加时就炸。
     */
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
            // PDF 的 /ID 必须固定下来：PDFBox 默认每次 save 生成**随机** ID，
            // 于是同种子两次跑出的 PDF 逐字节不同（实测 sha256 三次三样），
            // 而 verify/replay 全建立在逐字节比对上——那会让 PDF 批次永远
            // 「复现不一致」，而内容其实一模一样。
            // 用本输出端自己的身份（目标路径 + 标题 + 列）派生一个稳定值：
            // 同配置两次跑得到同一个 ID，不同输出得到不同 ID
            // （不能用常量——那会让所有 PDF 共享同一文档标识）。
            document.setDocumentId(stableDocumentId());
            document.save(target.toFile());
            document.close();
        } catch (IOException e) {
            throw new UncheckedIOException("写 PDF 失败：" + target, e);
        }
    }

    /**
     * 由输出端自己的身份派生文档 ID（64 位）。
     *
     * <p>刻意**不含种子与数据内容**：{@link SinkContext} 不给种子
     * （只有 target/encoding/options），而内容要等 save 之后才知道。
     * 这已足以修掉"随机"这个病根——同脚本同配置两次跑出的 PDF 逐字节相同；
     * 不同输出端/不同 path 得到不同 ID，不会退化成都一样。
     */
    /**
     * 由输出端自己的身份派生文档 ID（64 位）。
     *
     * <p>刻意只用**文件名**而非完整路径：批次目录名带时间戳
     * （{@code {date}_{time}_{batch}}），两次运行落在不同目录，
     * 用完整路径会让"同配置两次跑"也得到不同 ID——那正好没修掉病根。
     *
     * <p>也刻意**不含种子与数据内容**：{@link SinkContext} 不给种子
     * （只有 target/encoding/options），而内容要等 save 之后才知道。
     * 这已足以修掉"随机"这个病根——同脚本同配置两次跑出的 PDF 逐字节相同；
     * 不同输出端/不同文件名得到不同 ID，不会退化成都一样。
     */
    private long stableDocumentId() {
        try {
            StringBuilder seed = new StringBuilder(target.getFileName().toString());
            if (title != null) {
                seed.append('\u0001').append(title);
            }
            if (columns != null) {
                seed.append('\u0002').append(String.join("\u0003", columns));
            }
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(seed.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            long id = 0;
            for (int i = 0; i < 8; i++) {
                id = (id << 8) | (digest[i] & 0xFF);
            }
            return id;
        } catch (java.security.NoSuchAlgorithmException e) {
            // SHA-256 是 JDK 必有的算法；真取不到就退回常量（仍好过随机）
            return 0x6804C4L;
        }
    }

    @Override
    public java.util.List<Path> artifacts() {
        return target == null ? java.util.List.of() : java.util.List.of(target);
    }

    private void draw(String line) {
        try {
            if (y < MARGIN) {
                content.close();
                newPage();
            }
            content.beginText();
            content.setFont(font, fontSize);
            content.newLineAtOffset(MARGIN, y);
            content.showText(line);
            content.endText();
            y -= lineHeight;
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "文本含当前字体无法表示的字符（如中文）——请用 font 参数指定中文字体："
                            + e.getMessage(), e);
        } catch (IOException e) {
            throw new UncheckedIOException("写 PDF 内容失败", e);
        }
    }

    /**
     * 加载用户指定的 TTF/OTF 字体（中文必需）；加载失败时报明是字体文件的问题。
     *
     * <p>**只支持单个 TTF/OTF，不支持 .ttc（字体集合）**：集合要走另一条解析路径
     * （PDFBox 的 {@code TrueTypeCollection}），本处用 {@code PDType0Font.load}
     * 直接读单字体。Windows 上 {@code simsun.ttc} / {@code msyh.ttc} 都会因此失败，
     * 所以报错里要点明"给 .ttf/.otf"——原报错只写"中文可用 SimSun / SimHei 等"，
     * 而宋体在 Windows 上正是 {@code simsun.ttc}：用户照话去找、拿回 ttc、
     * 再撞一次同一条错（实测如此，白绕一圈）。
     */
    private PDFont loadChineseFont(String fontPath) {
        File file = new File(fontPath);
        if (!file.isFile()) {
            throw new IllegalArgumentException("PDF 字体文件不存在：" + fontPath
                    + "（中文输出必须指定 font，内置 Helvetica 只支持拉丁字符）");
        }
        try {
            return PDType0Font.load(document, file);
        } catch (IOException e) {
            throw new IllegalArgumentException("PDF 字体文件无法加载：" + fontPath
                    + "（只支持**单个 .ttf / .otf**，不支持 .ttc 字体集合——"
                    + "Windows 的 SimSun/微软雅黑正是 .ttc，请改用 SimHei"
                    + "（simhei.ttf）等单字体文件）：" + e.getMessage(), e);
        }
    }

    private void newPage() throws IOException {
        PDPage page = new PDPage(PDRectangle.A4);
        document.addPage(page);
        content = new PDPageContentStream(document, page);
        y = page.getMediaBox().getHeight() - MARGIN;
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static float floatOr(Object v, float def) {
        if (v == null) {
            return def;
        }
        return v instanceof Number n ? n.floatValue() : Float.parseFloat(String.valueOf(v).trim());
    }

    private static List<String> stringList(Object v) {
        if (!(v instanceof List<?> list)) {
            return null;
        }
        List<String> out = new ArrayList<>(list.size());
        for (Object item : list) {
            out.add(String.valueOf(item));
        }
        return out;
    }
}
