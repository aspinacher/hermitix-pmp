package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.kernel.DefaultRng;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 关联映射：{@code by} 的取值规则与参数校验（见 docs/02 §3.4）。
 *
 * <p>此前该类**零测试覆盖**——它是「行号怎么映射到被引用行」的唯一实现，
 * 错了会直接产出错位的数据，却不报任何错，故补上。
 */
class MappingsTest {

    private static long apply(String by, long row) {
        return Mappings.apply(by, row, new DefaultRng(20261109L));
    }

    @Test
    void oneToOneIsIdentity() {
        for (long row : new long[] {0, 1, 2, 999}) {
            assertEquals(row, apply("oneToOne", row));
            assertEquals(row, apply(null, row), "未指定时默认一对一");
            assertEquals(row, apply("  ", row), "空白等价于未指定");
        }
    }

    @Test
    void modDivFixedMapRowIndex() {
        assertEquals(2, apply("mod(4)", 10));
        assertEquals(0, apply("mod(4)", 0));
        assertEquals(2, apply("div(4)", 10));
        assertEquals(2, apply("fixed(2)", 10), "fixed 与行号无关，恒为参数");
        assertEquals(2, apply("fixed(2)", 0));
    }

    @Test
    void randomInIsDeterministicForSameSeed() {
        // 同行号 + 同种子 → 同结果（可复现的前提）
        assertEquals(apply("randomIn(5)", 3), apply("randomIn(5)", 3));
        // 且落在 [0, 5) 内
        for (long row = 0; row < 20; row++) {
            long v = apply("randomIn(5)", row);
            assertTrue(v >= 0 && v < 5, "randomIn(5) 应落在 [0,5)，实际 " + v);
        }
    }

    /**
     * 非法参数必须在**入口**报错，并说清是哪个 {@code by}。
     *
     * <p>早先 {@code mod(0)} 抛裸的 ArithmeticException、{@code mod(abc)} 抛
     * NumberFormatException；负参数最糟——{@code 10 / -4 = -2}，负行号一路流到
     * 关联解析处才报「关联越界：客户 第 -2 行」，看不出真正原因是 {@code div(-4)}。
     */
    @Test
    void invalidParametersFailAtEntryWithContext() {
        for (String bad : new String[] {"mod(0)", "div(0)", "mod(-4)", "div(-4)", "fixed(-1)"}) {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> apply(bad, 10), bad + " 应报错");
            assertTrue(ex.getMessage().contains(bad), "报错应带上 by 原文：" + ex.getMessage());
            assertTrue(ex.getMessage().contains("正整数"), ex.getMessage());
        }
        for (String bad : new String[] {"mod(abc)", "div(1.5)"}) {
            IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                    () -> apply(bad, 10), bad + " 应报错");
            assertTrue(ex.getMessage().contains("不是整数"), ex.getMessage());
        }
        for (String bad : new String[] {"mod4", "mod4)", "mod(4", "unknown(4)", "MOD(4)"}) {
            assertThrows(IllegalArgumentException.class, () -> apply(bad, 10),
                    bad + " 应判为无法识别");
        }
    }
}
