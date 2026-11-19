package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.GenContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 生成器读取字段参数的便捷方法。 */
final class Options {

    private Options() {
    }

    static String str(GenContext ctx, String key, String def) {
        Object v = ctx.options().get(key);
        return v == null ? def : String.valueOf(v);
    }

    static long lng(GenContext ctx, String key, long def) {
        Object v = ctx.options().get(key);
        if (v == null) {
            return def;
        }
        if (v instanceof Number n) {
            return n.longValue();
        }
        return Long.parseLong(String.valueOf(v).trim());
    }

    static int integer(GenContext ctx, String key, int def) {
        return (int) lng(ctx, key, def);
    }

    static double dbl(GenContext ctx, String key, double def) {
        Object v = ctx.options().get(key);
        if (v == null) {
            return def;
        }
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        return Double.parseDouble(String.valueOf(v).trim());
    }

    /** 取字符串列表：支持 List 或逗号分隔字符串。 */
    static List<String> strList(GenContext ctx, String key) {
        Object v = ctx.options().get(key);
        if (v == null) {
            return List.of();
        }
        if (v instanceof List<?> list) {
            List<String> out = new ArrayList<>(list.size());
            for (Object o : list) {
                out.add(String.valueOf(o));
            }
            return out;
        }
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) {
            return List.of();
        }
        return Arrays.stream(s.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }
}
