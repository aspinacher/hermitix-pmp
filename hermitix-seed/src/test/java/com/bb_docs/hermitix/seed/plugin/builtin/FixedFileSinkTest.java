package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.SinkContext;
import com.bb_docs.hermitix.seed.spi.model.ColumnSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FixedFileSinkTest {

    /** 测试用 SinkContext（避免依赖 core 模块）。 */
    private record Ctx(Path target, Charset encoding, Map<String, Object> options) implements SinkContext {
    }

    @Test
    void writesGbkFixedWidthFile(@TempDir Path dir) throws Exception {
        Charset gbk = Charset.forName("GBK");
        Path out = dir.resolve("订单对账.txt");

        FixedFileSink sink = new FixedFileSink();
        sink.open(new Ctx(out, gbk, Map.of(
                "columns", List.of(
                        ColumnSpec.leftText("name", 0, 8),
                        ColumnSpec.rightZero("amt", 8, 10)),
                "lineSep", "CRLF")));
        sink.write(new RowData("t", 0, 0, List.of(
                new RowData.NamedValue("name", Value.of("张三")),
                new RowData.NamedValue("amt", Value.ofInt(42)))));
        sink.write(new RowData("t", 1, 1, List.of(
                new RowData.NamedValue("name", Value.of("李四")),
                new RowData.NamedValue("amt", Value.ofInt(7)))));
        sink.close();

        String expected = "张三" + " ".repeat(4) + "0000000042\r\n"
                + "李四" + " ".repeat(4) + "0000000007\r\n";
        assertEquals(expected, new String(Files.readAllBytes(out), gbk));
    }

    @Test
    void acceptsMapColumnDefinitions(@TempDir Path dir) throws Exception {
        Charset gbk = Charset.forName("GBK");
        Path out = dir.resolve("t.txt");

        FixedFileSink sink = new FixedFileSink();
        sink.open(new Ctx(out, gbk, Map.of(
                "columns", List.of(
                        Map.of("field", "code", "at", 0, "len", 4, "align", "right", "pad", "0"),
                        Map.of("field", "name", "at", 4, "len", 8)),
                "lineSep", "NONE")));
        sink.write(new RowData("t", 0, 0, List.of(
                new RowData.NamedValue("code", Value.ofInt(1)),
                new RowData.NamedValue("name", Value.of("张三")))));
        sink.close();

        assertEquals("0001" + "张三" + " ".repeat(4),
                new String(Files.readAllBytes(out), gbk));
    }

    @Test
    void writesHeaderAndTrailerWithAggregates(@TempDir Path dir) throws Exception {
        Charset gbk = Charset.forName("GBK");
        Path out = dir.resolve("t.txt");

        FixedFileSink sink = new FixedFileSink();
        sink.open(new Ctx(out, gbk, Map.of(
                "columns", List.of(Map.of("field", "amt", "at", 0, "len", 19,
                        "align", "right", "pad", "0", "format", "0.00", "impliedScale", 2)),
                "lineSep", "LF",
                "header", Map.of("code", "H",
                        "columns", List.of(Map.of("value", "const:对账文件", "at", 1, "len", 10))),
                "trailer", Map.of("code", "T",
                        "columns", List.of(
                                Map.of("value", "count", "at", 1, "len", 6,
                                        "align", "right", "pad", "0"),
                                Map.of("value", "sum:amt", "at", 7, "len", 12,
                                        "align", "right", "pad", "0", "impliedScale", 2))))));
        sink.write(new RowData("t", 0, 0, List.of(
                new RowData.NamedValue("amt", Value.ofDecimal(new BigDecimal("12.34"))))));
        sink.write(new RowData("t", 1, 1, List.of(
                new RowData.NamedValue("amt", Value.ofDecimal(new BigDecimal("1.00"))))));
        sink.close();

        List<String> lines = Files.readAllLines(out, gbk);
        assertEquals(4, lines.size(), "头行 + 2 明细 + 尾行");
        // 关键：所有行一律同一字节宽度——否则下游按偏移解析会整体错位（docs/28 §11）
        for (String line : lines) {
            assertEquals(19, line.getBytes(gbk).length, "每一行都应是同一宽度：" + line);
        }
        assertEquals("H" + "对账文件", lines.get(0).strip());
        assertEquals("0000000000000001234", lines.get(1));
        assertEquals("0000000000000000100", lines.get(2));
        assertEquals("T000002000000001334", lines.get(3), "尾行应回填笔数与合计（12.34 + 1.00 = 13.34）");
    }

    /**
     * 汇总行比正文宽必须**报错**（不是补齐、更不是截断）。
     *
     * <p>头/尾一律渲染成正文行宽，所以「比正文窄」补空格即可；但「比正文宽」没法补——
     * 硬截断会静默砍掉合计数字。早年这里只打告警，结果是同一文件里 7/26/21 三种行宽
     * （见 docs/28 §11）。
     */
    @Test
    void rejectsSummaryBlockWiderThanBody(@TempDir Path dir) throws Exception {
        Charset gbk = Charset.forName("GBK");
        FixedFileSink sink = new FixedFileSink();
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> sink.open(new Ctx(dir.resolve("o.txt"), gbk, Map.of(
                        "columns", List.of(Map.of("field", "no", "at", 0, "len", 8)),
                        "trailer", Map.of("code", "T", "columns", List.of(
                                Map.of("value", "count", "at", 1, "len", 12)))))));
        assertTrue(ex.getMessage().contains("trailer"), ex.getMessage());
        assertTrue(ex.getMessage().contains("正文行宽"), ex.getMessage());
    }

    /** 汇总行比正文窄 → 补空格到正文宽度，并落成同一宽度。 */
    @Test
    void narrowerSummaryBlockIsPaddedToBodyWidth(@TempDir Path dir) throws Exception {
        Charset gbk = Charset.forName("GBK");
        Path out = dir.resolve("o.txt");
        FixedFileSink sink = new FixedFileSink();
        sink.open(new Ctx(out, gbk, Map.of(
                "columns", List.of(Map.of("field", "no", "at", 0, "len", 8)),
                "header", Map.of("code", "H"))));
        sink.write(new RowData("t", 0, 0, List.of(new RowData.NamedValue("no", Value.of("X1")))));
        sink.close();

        List<String> lines = Files.readAllLines(out, gbk);
        assertEquals(2, lines.size(), "头行 + 1 明细");
        for (String line : lines) {
            assertEquals(8, line.getBytes(gbk).length, "每一行都应是正文宽度 8：" + line);
        }
        assertEquals("H", lines.get(0).strip());
    }

    /**
     * 尾行 {@code sum:字段} 指向非数字字段时必须报错，不能悄悄少算。
     *
     * <p>早先是「转不了就跳过」：字段名拼错、或选成了姓名字段，尾行合计就少一块，
     * 而行数、格式都正常——只能靠人工对账发现。
     */
    @Test
    void sumOverNonNumericFieldFailsFast(@TempDir Path dir) throws Exception {
        Charset gbk = Charset.forName("GBK");
        FixedFileSink sink = new FixedFileSink();
        sink.open(new Ctx(dir.resolve("o.txt"), gbk, Map.of(
                "columns", List.of(Map.of("field", "name", "at", 0, "len", 9)),
                "trailer", Map.of("code", "T", "columns", List.of(
                        Map.of("value", "sum:name", "at", 1, "len", 8))))));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> sink.write(new RowData("t", 0, 0, List.of(
                        new RowData.NamedValue("name", Value.of("张三"))))));
        assertTrue(ex.getMessage().contains("sum:name"), ex.getMessage());
        assertTrue(ex.getMessage().contains("不是数字"), ex.getMessage());
    }

    /** 尾行取一个**根本不存在**的字段也要报错（同样是拼错）。 */
    @Test
    void sumOverMissingFieldFailsFast(@TempDir Path dir) throws Exception {
        Charset gbk = Charset.forName("GBK");
        FixedFileSink sink = new FixedFileSink();
        sink.open(new Ctx(dir.resolve("o.txt"), gbk, Map.of(
                "columns", List.of(Map.of("field", "name", "at", 0, "len", 9)),
                "trailer", Map.of("code", "T", "columns", List.of(
                        Map.of("value", "sum:typo", "at", 1, "len", 8))))));

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> sink.write(new RowData("t", 0, 0, List.of(
                        new RowData.NamedValue("name", Value.of("张三"))))));
        assertTrue(ex.getMessage().contains("sum:typo"), ex.getMessage());
    }
}
