package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.SinkContext;
import com.bb_docs.hermitix.seed.spi.model.Value;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PDF 输出端：分页、资源释放、超长文本。 */
class PdfSinkTest {

    private record Ctx(Path target, Map<String, Object> options) implements SinkContext {
        @Override
        public java.nio.charset.Charset encoding() {
            return StandardCharsets.UTF_8;
        }
    }

    /** 默认字体是 Helvetica，只支持拉丁字符——中文用例走 missingFont 那条。 */
    private static RowData row(long index) {
        return new RowData("t", index, index, List.of(
                new RowData.NamedValue("no", Value.of("R" + index)),
                new RowData.NamedValue("txt", Value.of("v" + index))));
    }

    @Test
    void writesPdfWithAllRows(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("a.pdf");
        PdfSink sink = new PdfSink();
        sink.open(new Ctx(out, Map.of("title", "Report")));
        for (int i = 0; i < 80; i++) {
            sink.write(row(i));
        }
        sink.close();

        assertTrue(Files.size(out) > 0, "应产出非空 PDF");
        try (PDDocument doc = org.apache.pdfbox.Loader.loadPDF(out.toFile())) {
            assertTrue(doc.getNumberOfPages() >= 1, "至少一页");
            // 80 行 × 14pt 行高 ≈ 远超单页，应自动分页
            assertTrue(doc.getNumberOfPages() >= 2,
                    "80 行应自动分页，实际 " + doc.getNumberOfPages() + " 页");
        }
    }

    /**
     * **同配置两次写出必须逐字节相同**——PDF 的 {@code /ID} 不能是随机的。
     *
     * <p>实测病根（2026-11-11）：PDFBox 每次 {@code save} 都生成一个随机文档 ID，
     * 于是同种子跑两次，PDF 的 sha256 三次三样，而 {@code verify}/{@code replay}
     * 全建立在逐字节比对上——PDF 批次永远"复现不一致"，内容却一模一样。
     * 把 `/ID` 屏蔽后比对，差异字节数为 **0**，即随机 ID 是唯一来源。
     *
     * <p>这里写**同一个文件名**跑两次（生产路径就是这样：同一脚本同一输出
     * 落在不同批次目录，文件名相同）——ID 由文件名+标题+列派生，
     * 所以两次得到同一个 ID、整份字节相同。
     * 这条断言的是字节，不只是"能打开"：能打开对随机 ID 毫无意见。
     */
    @Test
    void sameConfigurationProducesByteIdenticalPdf(@TempDir Path dir) throws Exception {
        Path dirA = Files.createDirectories(dir.resolve("runA"));
        Path dirB = Files.createDirectories(dir.resolve("runB"));
        for (Path out : List.of(dirA.resolve("t.pdf"), dirB.resolve("t.pdf"))) {
            PdfSink sink = new PdfSink();
            sink.open(new Ctx(out, Map.of("title", "Report")));
            for (int i = 0; i < 50; i++) {
                sink.write(row(i));
            }
            sink.close();
        }
        assertEquals(Files.size(dirA.resolve("t.pdf")), Files.size(dirB.resolve("t.pdf")),
                "字节数应相同");
        assertTrue(java.util.Arrays.equals(Files.readAllBytes(dirA.resolve("t.pdf")),
                        Files.readAllBytes(dirB.resolve("t.pdf"))),
                "同配置两次产出的 PDF 应逐字节相同（/ID 必须是确定的）");
    }

    /**
     * **不同输出必须得到不同文档 ID**——不能为求确定性而退化成常量。
     *
     * <p>只用文件名+标题+列派生：若图省事写死一个常量，这条会红。
     */
    @Test
    void differentOutputsGetDifferentDocumentIds(@TempDir Path dir) throws Exception {
        Path a = dir.resolve("a.pdf");
        Path b = dir.resolve("b.pdf");
        for (Path out : List.of(a, b)) {
            PdfSink sink = new PdfSink();
            sink.open(new Ctx(out, Map.of("title", "Report")));
            sink.write(row(0));
            sink.close();
        }
        assertFalse(documentIdOf(a).equals(documentIdOf(b)),
                "不同文件应得到不同 /ID，实测 " + documentIdOf(a) + " / " + documentIdOf(b));

        // 标题也参与派生：有/无标题应不同
        Path withTitle = dir.resolve("t1.pdf");
        Path without = dir.resolve("t2.pdf");
        write(withTitle, Map.of("title", "Something"));
        write(without, Map.of());
        assertFalse(documentIdOf(withTitle).equals(documentIdOf(without)),
                "有/无标题应得到不同 /ID");
    }

    private static void write(Path out, Map<String, Object> options) {
        PdfSink sink = new PdfSink();
        sink.open(new Ctx(out, options));
        sink.write(row(0));
        sink.close();
    }

    private static String documentIdOf(Path pdf) throws Exception {
        byte[] raw = Files.readAllBytes(pdf);
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("/ID \\[<([0-9A-Fa-f]+)>")
                .matcher(new String(raw, java.nio.charset.StandardCharsets.ISO_8859_1));
        assertTrue(m.find(), "PDF 里应有 /ID");
        return m.group(1);
    }

    /** close 之后再 close 不应抛异常——分页路径已 close 过 content 一次。 */
    @Test
    void closeIsIdempotent(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("b.pdf");
        PdfSink sink = new PdfSink();
        sink.open(new Ctx(out, Map.of()));
        for (int i = 0; i < 300; i++) {
            sink.write(row(i));
        }
        sink.close();
        sink.close();
    }

    /**
     * 超长单行不能写坏文件——PDFBox 的 {@code showText} 不做换行，
     * 超宽文本会画出页面右边界（内容丢失），但至少不能让 save 失败。
     */
    @Test
    void veryLongLineDoesNotCorruptFile(@TempDir Path dir) throws Exception {
        Path out = dir.resolve("c.pdf");
        PdfSink sink = new PdfSink();
        sink.open(new Ctx(out, Map.of()));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            sb.append("long-text-segment").append(i);
        }
        sink.write(new RowData("t", 0, 0, List.of(
                new RowData.NamedValue("c", Value.of(sb.toString())))));
        sink.close();

        assertTrue(Files.size(out) > 0);
        try (PDDocument doc = org.apache.pdfbox.Loader.loadPDF(out.toFile())) {
            assertEquals(1, doc.getNumberOfPages(), "单行长文本应仍在一页内");
        }
    }

    /** 指定的字体文件不存在 → 应给出明确错误，而不是把半初始化状态留到 close。 */
    @Test
    void missingFontFileReportsClearly(@TempDir Path dir) throws Exception {
        PdfSink sink = new PdfSink();
        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> sink.open(new Ctx(dir.resolve("d.pdf"), Map.of(
                        "font", dir.resolve("不存在的字体.ttf").toString()))));
        assertTrue(ex.getMessage() != null && ex.getMessage().contains("字体"),
                "报错应点明是字体问题：" + ex.getMessage());
    }

    /**
     * **.ttc 字体集合必须被明确拒绝，并说清"只支持单个 ttf/otf"。**
     *
     * <p>Windows 上宋体/微软雅黑都是 {@code .ttc}，而 {@code PDType0Font.load}
     * 只读单字体——用户照一句笼统的"需要有效 TTF"去找，十有八九拿回 ttc 再撞一次。
     * 实测原报错只说"中文可用 SimSun / SimHei 等"，而 SimSun 恰是 .ttc，
     * 照它找必然失败。故报错必须点出"不支持 .ttc 集合"。
     */
    @Test
    void ttcFontCollectionIsRejectedWithActionableMessage(@TempDir Path dir) throws Exception {
        // 造一个 .ttc 后缀的文件：内容无需合法，因为后缀+解析都会失败在字体上
        Path ttc = dir.resolve("msyh.ttc");
        Files.write(ttc, "not a real collection".getBytes(StandardCharsets.UTF_8));
        PdfSink sink = new PdfSink();
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> sink.open(new Ctx(dir.resolve("c.pdf"), Map.of("font", ttc.toString()))));
        assertTrue(ex.getMessage().contains("ttc"),
                "报错必须点明不支持 .ttc 字体集合：" + ex.getMessage());
        assertTrue(ex.getMessage().contains("ttf") || ex.getMessage().contains("otf"),
                "报错要说清支持什么（单个 ttf/otf）：" + ex.getMessage());
        assertTrue(ex.getMessage().contains("SimHei") || ex.getMessage().contains("simhei"),
                "报错该给一个 Windows 上真能用的例子（simhei.ttf）：" + ex.getMessage());
    }
}
