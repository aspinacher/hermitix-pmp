package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.model.ColumnSpec;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 定长文件头行 / 尾行（汇总行）的布局与渲染（见 docs/12 §5、docs/24 §6）。
 *
 * <p>块形如 {@code [code: "T", columns: [[value: "count", at: 1, len: 6], ...]]}；
 * 取值 spec 支持 {@code count} / {@code sum:字段} / {@code const:文本}。
 *
 * <p>{@code ownWidth: true}（docs/12 §5.1 的多段布局）声明「本段按**自己声明的宽度**
 * 输出」——头/尾与正文行宽不同是合法需求（如 9 字节头 + 46 字节明细），
 * 但必须显式开启：不开时渲染仍补齐到正文行宽（历史行为，产物不变），
 * 「写漏列导致意外多行宽」的场景由 check 的 SINK17 警告提示。
 * 公开 parse/width 给 {@code ScriptValidator} 复用——宽度解析只此一处，
 * 两处各算必然漂移。
 */
public final class SummaryBlock {

    private record Cell(int at, int len, ColumnSpec.Align align, char pad,
                        String format, int impliedScale, String value) {
    }

    private final List<Cell> cells;
    private final int width;
    private final Set<String> sumTargets;
    private final boolean ownWidth;

    private SummaryBlock(List<Cell> cells, int width, Set<String> sumTargets, boolean ownWidth) {
        this.cells = cells;
        this.width = width;
        this.sumTargets = sumTargets;
        this.ownWidth = ownWidth;
    }

    public static SummaryBlock parse(Map<String, Object> block) {
        List<Cell> cells = new ArrayList<>();
        Set<String> sums = new LinkedHashSet<>();
        int cursor = 0;

        Object code = block.get("code");
        if (code != null) {
            cells.add(new Cell(0, 1, ColumnSpec.Align.LEFT, ' ', null, 0, "const:" + code));
            cursor = 1;
        }

        Object columns = block.get("columns");
        if (columns instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> m)) {
                    throw new IllegalArgumentException("汇总列定义必须是 Map：" + o);
                }
                int at = intOr(m.get("at"), cursor);
                int len = intOr(m.get("len"), 0);
                if (len <= 0) {
                    throw new IllegalArgumentException("汇总列宽度必须为正：at=" + at);
                }
                if (at < cursor) {
                    throw new IllegalArgumentException("汇总列位置重叠：at=" + at + " 早于 " + cursor);
                }
                ColumnSpec.Align align = "right".equalsIgnoreCase(String.valueOf(m.get("align")))
                        ? ColumnSpec.Align.RIGHT : ColumnSpec.Align.LEFT;
                char pad = Cells.padOf(m.get("pad"), align);
                String format = m.get("format") == null ? null : String.valueOf(m.get("format"));
                String value = m.get("value") == null ? null : String.valueOf(m.get("value"));
                cells.add(new Cell(at, len, align, pad, format, intOr(m.get("impliedScale"), 0), value));
                if (value != null && value.startsWith("sum:")) {
                    sums.add(value.substring(4));
                }
                cursor = at + len;
            }
        }
        boolean ownWidth = Boolean.parseBoolean(String.valueOf(block.get("ownWidth")));
        return new SummaryBlock(cells, cursor, sums, ownWidth);
    }

    public int width() {
        return width;
    }

    public boolean ownWidth() {
        return ownWidth;
    }

    Set<String> sumTargets() {
        return sumTargets;
    }

    /**
     * 渲染为一行。
     *
     * <p>默认渲染到 {@code lineWidth}（正文行宽）：头/尾行通常只声明几个单元格，
     * 自身宽度远小于正文，补齐空格让整个文件行宽一致；声明超出正文宽度则报错——
     * 硬截断会静默丢掉合计数字。
     *
     * <p>{@code ownWidth} 时按**自身声明宽度**渲染（多段布局，docs/12 §5.1）：
     * 头/尾与正文各是各的行宽，由「记录类型码」区分，下游按类型解析。
     */
    public byte[] render(long count, Map<String, BigDecimal> sums, Charset cs, int lineWidth) {
        int target = ownWidth ? width : lineWidth;
        if (!ownWidth && width > lineWidth) {
            throw new IllegalArgumentException("汇总行宽 " + width + " 超出正文行宽 " + lineWidth
                    + "：同一定长文件各行宽度必须一致（请调宽正文 columns，或收窄汇总列；"
                    + "若这是刻意的多段布局，请给该块加 ownWidth: true，见 docs/12 §5.1）");
        }
        byte[] line = new byte[target];
        Arrays.fill(line, (byte) 0x20);
        for (Cell c : cells) {
            byte[] cell = Cells.render(text(c, count, sums), c.len(), c.align(), c.pad(), cs);
            System.arraycopy(cell, 0, line, c.at(), cell.length);
        }
        return line;
    }

    private static String text(Cell c, long count, Map<String, BigDecimal> sums) {
        String value = c.value();
        if (value == null) {
            return "";
        }
        if (value.equals("count")) {
            return Long.toString(count);
        }
        if (value.startsWith("sum:")) {
            BigDecimal total = sums.get(value.substring(4));
            return total == null ? "0" : Cells.decimal(total, c.format(), c.impliedScale());
        }
        if (value.startsWith("const:")) {
            return value.substring(6);
        }
        throw new IllegalArgumentException("无法识别的汇总取值：" + value);
    }

    private static int intOr(Object v, int def) {
        if (v == null) {
            return def;
        }
        if (v instanceof Number n) {
            return n.intValue();
        }
        return Integer.parseInt(String.valueOf(v).trim());
    }
}
