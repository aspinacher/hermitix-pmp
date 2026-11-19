package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.Rng;

/**
 * 关联的行号映射函数（见 docs/02 §3.4）。映射确定性，{@code randomIn} 走本字段的种子流。
 *
 * <p>参数**必须为正**，且在入口校验：早先 {@code mod(0)} 抛裸的 {@code ArithmeticException}
 * （/ by zero）、{@code mod(abc)} 抛 {@code NumberFormatException}；负参数更糟——
 * Java 的 {@code 10 / -4 = -2}，负行号一路流到关联解析处才报「关联越界：客户 第 -2 行」，
 * 用户根本看不出真正原因是 {@code by: "div(-4)"} 写错了。全部在这里拦下并说清楚。
 */
final class Mappings {

    private Mappings() {
    }

    static long apply(String by, long rowIndex, Rng rng) {
        String s = by == null ? "oneToOne" : by.trim();
        if (s.isEmpty() || "oneToOne".equals(s)) {
            return rowIndex;
        }
        int lp = s.indexOf('(');
        if (lp < 0 || !s.endsWith(")")) {
            throw new IllegalArgumentException("无法识别的关联映射：" + by
                    + "（形如 mod(4) / div(4) / fixed(2) / randomIn(5)）");
        }
        String name = s.substring(0, lp).trim();
        long arg = parseArg(by, s.substring(lp + 1, s.length() - 1));
        return switch (name) {
            // 用 floorMod：即使将来允许负的行号，结果也落在 [0, arg) 内，不会产出负索引
            case "mod" -> Math.floorMod(rowIndex, arg);
            case "div" -> rowIndex / arg;
            case "fixed" -> arg;
            case "randomIn" -> rng.nextInt(0, (int) arg);
            default -> throw new IllegalArgumentException("无法识别的关联映射：" + by
                    + "（支持 mod / div / fixed / randomIn）");
        };
    }

    /** 解析映射参数；必须是正整数，否则报出「哪个 by、给了什么、要求什么」。 */
    private static long parseArg(String by, String raw) {
        long value;
        try {
            value = Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "关联映射 " + by + " 的参数不是整数：[" + raw.trim() + "]");
        }
        if (value <= 0) {
            throw new IllegalArgumentException("关联映射 " + by + " 的参数必须是正整数，当前为 "
                    + value + "（行号不能为负，除数也不能为 0）");
        }
        if (value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("关联映射 " + by + " 的参数超出范围：" + value);
        }
        return value;
    }
}
