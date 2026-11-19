package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.model.ColumnSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FixedLayoutTest {

    private static final Charset GBK = Charset.forName("GBK");

    private static RowData row(RowData.NamedValue... values) {
        return new RowData("t", 0, 0, List.of(values));
    }

    @Test
    void textLeftAlignedWithSpacePadding() {
        FixedLayout layout = FixedLayout.of(List.of(ColumnSpec.leftText("name", 0, 8)));
        byte[] line = layout.encode(row(new RowData.NamedValue("name", Value.of("张三"))), GBK);
        assertEquals(8, line.length, "宽度按字节计");
        assertEquals("张三" + " ".repeat(4), new String(line, GBK));
    }

    @Test
    void numberRightAlignedWithZeroPadding() {
        FixedLayout layout = FixedLayout.of(List.of(ColumnSpec.rightZero("amt", 0, 10)));
        byte[] line = layout.encode(row(new RowData.NamedValue("amt", Value.ofInt(123))), GBK);
        assertEquals("0000000123", new String(line, GBK));
    }

    @Test
    void chineseTruncatedWithoutSplitting() {
        // 宽度 5 字节；"张三丰"=6 字节(GBK)，只能放 2 字(4 字节)+1 空格
        FixedLayout layout = FixedLayout.of(List.of(ColumnSpec.leftText("name", 0, 5)));
        byte[] line = layout.encode(row(new RowData.NamedValue("name", Value.of("张三丰"))), GBK);
        assertEquals(5, line.length);
        assertEquals("张三" + " ", new String(line, GBK), "不得切断汉字");
    }

    /**
     * **代理对**（emoji）也必须整字符截断，不能留半个。
     *
     * <p>单字节汉字那条（{@link #chineseTruncatedWithoutSplitting}）只覆盖
     * 「一个字符 = 多个字节」。代理对在 UTF-8 下占 4 字节、在 Java 里是**两个 char**，
     * 所以按 {@code String.length()} 二分（而不是按码点数）的实现很容易切在中间——
     * 切坏了产物不是"短一点」，而是非法字节序列，下游解码出替换字符。
     *
     * <p>实测（2026-11-10 九组边界）：len=1/2/3 放 emoji 都截成**空 + 填充**，
     * len=4 完整留下，len=7 放三个截成一个 +3 填充。
     */
    @Test
    void surrogatePairsAreNeverSplit() {
        Charset utf8 = StandardCharsets.UTF_8;
        // 放不下一个完整 emoji 的宽度 → 必须截成 0 个字符，其余全填充
        for (int len : new int[] {1, 2, 3}) {
            FixedLayout layout = FixedLayout.of(List.of(ColumnSpec.leftText("e", 0, len)));
            byte[] line = layout.encode(
                    row(new RowData.NamedValue("e", Value.of("😀"))), utf8);
            assertEquals(len, line.length, "行宽必须恰好 " + len);
            assertEquals(" ".repeat(len), new String(line, utf8),
                    "放不下一个 emoji 时应整字截掉并填充，而不是留半个：" + List.of(line));
        }
        // 刚好放得下 4 字节 → 完整保留
        FixedLayout exact = FixedLayout.of(List.of(ColumnSpec.leftText("e", 0, 4)));
        byte[] line = exact.encode(row(new RowData.NamedValue("e", Value.of("😀"))), utf8);
        assertEquals("😀", new String(line, utf8));

        // 一个 + 填充：7 字节放三个（12 字节）→ 只留一个（4 字节）+ 3 填充
        FixedLayout partial = FixedLayout.of(List.of(ColumnSpec.leftText("e", 0, 7)));
        byte[] line7 = partial.encode(row(new RowData.NamedValue("e", Value.of("😀😀😀"))), utf8);
        assertEquals("😀   ", new String(line7, utf8));
    }

    /**
     * 目标编码装不下的字符必须**报错**，不能静默替换成 `?`。
     *
     * <p>早先 {@code String.getBytes} 默认 REPLACE：emoji 在 GBK 下变成一个
     * 字面问号，静静躺在定长文件里——用户会以为库里真是这个值。
     * 实测（docs/26 §25）：{@code a😀b} 放 GBK 列会得到 {@code a?b}。
     */
    @Test
    void unencodableCharacterFailsInsteadOfBecomingQuestionMark() {
        FixedLayout layout = FixedLayout.of(List.of(ColumnSpec.leftText("v", 0, 6)));

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> layout.encode(row(new RowData.NamedValue("v", Value.of("a😀b"))), GBK));
        assertTrue(e.getMessage().contains("U+1F600"),
                "应指出是哪个字符装不下：" + e.getMessage());
        assertTrue(e.getMessage().contains("GBK"),
                "应指出目标编码：" + e.getMessage());

        // 反证：GBK 能表示的普通中文照常出，别为了防 emoji 把中文也拦了
        byte[] line = layout.encode(row(new RowData.NamedValue("v", Value.of("北京"))), GBK);
        assertEquals("北京" + " ".repeat(2), new String(line, GBK));
    }

    @Test
    void impliedScaleDropsDecimalPoint() {
        FixedLayout layout = FixedLayout.of(List.of(
                new ColumnSpec("amt", 0, 12, ColumnSpec.Align.RIGHT, '0', "0.00", 2)));
        byte[] line = layout.encode(
                row(new RowData.NamedValue("amt", Value.ofDecimal(new BigDecimal("1234.56")))), GBK);
        assertEquals("000000123456", new String(line, GBK));
    }

    @Test
    void columnsAutoPositionedSequentially() {
        FixedLayout layout = FixedLayout.of(List.of(
                ColumnSpec.leftText("a", -1, 4),
                ColumnSpec.leftText("b", -1, 4)));
        assertEquals(8, layout.width());
        byte[] line = layout.encode(row(
                new RowData.NamedValue("a", Value.of("AB")),
                new RowData.NamedValue("b", Value.of("CD"))), GBK);
        assertEquals("AB" + " ".repeat(2) + "CD" + " ".repeat(2), new String(line, GBK));
    }

    @Test
    void overlappingColumnsRejected() {
        assertThrows(IllegalArgumentException.class, () -> FixedLayout.of(List.of(
                ColumnSpec.leftText("a", 0, 4),
                ColumnSpec.leftText("b", 2, 4))));
    }

    @Test
    void missingFieldRendersBlank() {
        FixedLayout layout = FixedLayout.of(List.of(ColumnSpec.leftText("none", 0, 4)));
        byte[] line = layout.encode(row(), GBK);
        assertEquals(" ".repeat(4), new String(line, GBK));
    }

    /**
     * **多字节填充字符**的零头必须明确报错，不能悄悄产出坏行。
     *
     * <p>早先按字节循环 {@code one[i % one.length]}，剩余字节数为奇数时会把一个多字节
     * 字符的首字节落在末尾——实测全角零 '０'（GBK A3 B0）补 3 字节得到
     * {@code A3 B0 A3}，解码成 {@code ０�}：定长文件里混进替换字符，
     * 而**行宽看起来是对的**，所以这类损坏极难在事后发现。
     */
    @Test
    void multiBytePadCannotFillOddRemainder() {
        // 值 "77" 在 GBK 下占 2 字节；列宽 6 → 需补 4 字节（2 个全角零），正好放得下
        byte[] even = FixedLayout.of(List.of(
                        new ColumnSpec("amt", 0, 6, ColumnSpec.Align.RIGHT, '０', null, 0)))
                .encode(row(new RowData.NamedValue("amt", Value.of("77"))), GBK);
        assertEquals("００" + "77", new String(even, GBK));

        // 列宽 5 → 需补 3 字节，放不下 2 个全角零也不够 1 个半 → 必须报错
        assertThrows(IllegalArgumentException.class, () -> FixedLayout.of(List.of(
                        new ColumnSpec("amt", 0, 5, ColumnSpec.Align.RIGHT, '０', null, 0)))
                .encode(row(new RowData.NamedValue("amt", Value.of("77"))), GBK),
                "多字节填充字符遇上零头应明确报错，而不是产出带替换字符的行");
    }

    /** 单字节填充字符的零头不受影响（最常见的空格 / 0 填充）。 */
    @Test
    void singleBytePadStillHandlesOddRemainder() {
        byte[] line = FixedLayout.of(List.of(
                        new ColumnSpec("t", 0, 5, ColumnSpec.Align.RIGHT, ' ', null, 0)))
                .encode(row(new RowData.NamedValue("t", Value.of("ab"))), GBK);
        assertEquals("   ab", new String(line, GBK));
    }

    /**
     * 配置里的 {@code pad} 必须是**恰好一个字符**。
     *
     * <p>早先 {@code charAt(0)}：写成 {@code "xy"} 会静默只取 {@code 'x'}
     * （用户以为填的是 xy），写成空串则抛裸的 {@code StringIndexOutOfBoundsException}，
     * 报错里看不出是哪个配置项。两条都应改成明确的参数错误。
     */
    @Test
    void padMustBeExactlyOneChar() {
        // 正常：单字符 pad 应被接受并生效
        byte[] line = FixedLayout.fromOptions(Map.of("columns", List.of(
                        Map.of("field", "a", "at", 0, "len", 5, "align", "right", "pad", "*"))))
                .encode(row(new RowData.NamedValue("a", Value.of("ab"))), GBK);
        assertEquals("***ab", new String(line, GBK), "pad 用 * 时应生效");

        // 多字符：明确报错，而不是静默取第一个
        assertThrows(IllegalArgumentException.class, () -> FixedLayout.fromOptions(Map.of(
                "columns", List.of(Map.of("field", "a", "at", 0, "len", 4, "pad", "xy")))));

        // 空串：明确报错，而不是裸的 StringIndexOutOfBoundsException
        assertThrows(IllegalArgumentException.class, () -> FixedLayout.fromOptions(Map.of(
                "columns", List.of(Map.of("field", "a", "at", 0, "len", 4, "pad", "")))));
    }
}
