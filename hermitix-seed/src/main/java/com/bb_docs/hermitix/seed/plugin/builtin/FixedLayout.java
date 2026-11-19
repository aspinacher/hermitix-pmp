package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.model.ColumnSpec;
import com.bb_docs.hermitix.seed.spi.model.FieldType;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 定长正文行的布局：解析列位置、按目标编码安全序列化（见 docs/12 §2/§3）。 */
public final class FixedLayout {

    private record Resolved(String field, int at, int len, ColumnSpec.Align align, char pad,
                            String format, int impliedScale) {
    }

    private final List<Resolved> columns;
    private final int width;

    private FixedLayout(List<Resolved> columns, int width) {
        this.columns = columns;
        this.width = width;
    }

    /** 从输出配置解析布局（读 {@code columns} 项，见 docs/24 §6）。 */
    public static FixedLayout fromOptions(Map<String, Object> options) {
        return of(Columns.parse(options.get("columns")));
    }

    /** 解析并校验列定义：{@code at < 0} 按顺序自动定位；相邻列不得重叠。 */
    public static FixedLayout of(List<ColumnSpec> specs) {
        if (specs == null || specs.isEmpty()) {
            throw new IllegalArgumentException("定长布局至少需要一个列定义");
        }
        List<Resolved> resolved = new ArrayList<>(specs.size());
        int cursor = 0;
        for (ColumnSpec s : specs) {
            if (s.len() <= 0) {
                throw new IllegalArgumentException("列宽必须为正：" + s.field() + " len=" + s.len());
            }
            int at = s.at() >= 0 ? s.at() : cursor;
            if (at < cursor) {
                throw new IllegalArgumentException("列位置重叠：" + s.field() + " at=" + at + " 早于上一列结束 " + cursor);
            }
            resolved.add(new Resolved(s.field(), at, s.len(), s.align(), s.pad(),
                    s.format(), s.impliedScale()));
            cursor = at + s.len();
        }
        return new FixedLayout(resolved, cursor);
    }

    /** 行字节宽度。 */
    public int width() {
        return width;
    }

    /** 各列的起始字节偏移（供预览标尺）。 */
    public List<Integer> columnStarts() {
        return columns.stream().map(Resolved::at).toList();
    }

    /** 把一行序列化为定长字节；未被列覆盖的区域填空格。 */
    public byte[] encode(RowData row, Charset cs) {
        byte[] line = new byte[width];
        Arrays.fill(line, (byte) 0x20);
        for (Resolved c : columns) {
            String text = text(row.value(c.field()), c);
            byte[] cell = Cells.render(text, c.len(), c.align(), c.pad(), cs);
            System.arraycopy(cell, 0, line, c.at(), cell.length);
        }
        return line;
    }

    private static String text(Value v, Resolved c) {
        if (v == null || v.isNull()) {
            return "";
        }
        if (v.type() == FieldType.DECIMAL && v.raw() instanceof BigDecimal bd) {
            return Cells.decimal(bd, c.format(), c.impliedScale());
        }
        return v.asText();
    }
}
