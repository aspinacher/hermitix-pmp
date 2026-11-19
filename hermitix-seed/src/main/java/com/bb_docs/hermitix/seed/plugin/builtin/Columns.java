package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.model.ColumnSpec;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 解析列定义：支持 {@link ColumnSpec} 与 Map 两种形态（脚本里通常是 Map）。 */
public final class Columns {

    private Columns() {
    }

    public static List<ColumnSpec> parse(Object option) {
        if (option == null) {
            throw new IllegalArgumentException("缺少 columns 参数");
        }
        if (!(option instanceof List<?> list)) {
            throw new IllegalArgumentException("columns 必须是列表");
        }
        List<ColumnSpec> specs = new ArrayList<>(list.size());
        for (Object o : list) {
            if (o instanceof ColumnSpec cs) {
                specs.add(cs);
            } else if (o instanceof Map<?, ?> m) {
                specs.add(fromMap(m));
            } else {
                throw new IllegalArgumentException("无法识别的列定义：" + o);
            }
        }
        return specs;
    }

    private static ColumnSpec fromMap(Map<?, ?> m) {
        String field = String.valueOf(m.get("field"));
        int at = intOr(m.get("at"), -1);
        int len = intOr(m.get("len"), 0);
        ColumnSpec.Align align = "right".equalsIgnoreCase(String.valueOf(m.get("align")))
                ? ColumnSpec.Align.RIGHT : ColumnSpec.Align.LEFT;
        char pad = Cells.padOf(m.get("pad"), align);
        String format = m.get("format") == null ? null : String.valueOf(m.get("format"));
        return new ColumnSpec(field, at, len, align, pad, format, intOr(m.get("impliedScale"), 0));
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
