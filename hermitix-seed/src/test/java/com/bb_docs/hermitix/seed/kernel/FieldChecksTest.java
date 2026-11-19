package com.bb_docs.hermitix.seed.kernel;

import com.bb_docs.hermitix.seed.spi.model.Value;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 字段级校验：notNull / min / max / regex 与失败策略（见 docs/09 §3.1）。
 *
 * <p>此类此前**零直接覆盖**——它跑在 `Engine` 的重掷循环里，出问题表现为
 * 「该拦的值没拦」或「不该拦的被拦」，都很隐蔽。
 */
class FieldChecksTest {

    private static String check(Map<String, Object> params, Value value) {
        return FieldChecks.check(params, value);
    }

    private static Map<String, Object> params(Object check) {
        return Map.of("check", check);
    }

    // ---- 没有 check 配置 ----

    @Test
    void noCheckAlwaysPasses() {
        assertNull(FieldChecks.check(Map.of(), Value.ofInt(5)));
        assertNull(FieldChecks.check(params(Map.of()), null));
    }

    // ---- notNull ----

    @Test
    void notNullRejectsNullAndEmpty() {
        Map<String, Object> p = params(Map.of("notNull", true));
        assertEquals("不能为空", check(p, Value.nil()));
        assertEquals("不能为空", check(p, Value.of("")));
        assertNull(check(p, Value.of("x")));
    }

    @Test
    void notNullFalseIsIgnored() {
        assertNull(check(params(Map.of("notNull", false)), Value.of("")));
    }

    /** 纯空白串算不算空？**算**——定长/CSV 里一个空格填充的字段等于没有内容。 */
    @Test
    void notNullRejectsBlankOnlyString() {
        assertEquals("不能为空", check(params(Map.of("notNull", true)), Value.of("   ")));
        assertNull(check(params(Map.of("notNull", true)), Value.of(" x ")));
    }

    // ---- min / max ----

    @Test
    void minMaxApplyToNumbers() {
        Map<String, Object> p = params(Map.of("min", 10, "max", 20));
        assertNull(check(p, Value.ofInt(15)));
        assertEquals("小于下限 10", check(p, Value.ofInt(9)));
        assertEquals("大于上限 20", check(p, Value.ofInt(21)));
        assertNull(check(p, Value.ofDecimal(new BigDecimal("10.00"))));
        assertEquals("小于下限 10", check(p, Value.ofDecimal(new BigDecimal("9.99"))));
    }

    @Test
    void minMaxBoundariesAreInclusive() {
        Map<String, Object> p = params(Map.of("min", 0, "max", 100));
        assertNull(check(p, Value.ofInt(0)));
        assertNull(check(p, Value.ofInt(100)));
    }

    /** min/max 写在**非数字字段**上属配置错误，应提示而不是静默无效。 */
    @Test
    void minMaxOnTextFieldIsReportedAsMisconfig() {
        Map<String, Object> p = params(Map.of("min", 10));
        IllegalArgumentException ex = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class,
                () -> check(p, Value.of("张三")));
        assertTrue(ex.getMessage().contains("min"), ex.getMessage());
        assertTrue(ex.getMessage().contains("数字"), ex.getMessage());
    }

    @Test
    void malformedMinIsIgnored() {
        assertNull(check(params(Map.of("min", "abc")), Value.ofInt(5)),
                "min 写错时应视为未配置，而不是崩");
    }

    // ---- regex ----

    @Test
    void regexAnchorsWholeText() {
        Map<String, Object> p = params(Map.of("regex", "\\d{4}"));
        assertNull(check(p, Value.of("1234")));
        assertEquals("不匹配正则 \\d{4}", check(p, Value.of("12345")));
        assertEquals("不匹配正则 \\d{4}", check(p, Value.of("abc")));
    }

    @Test
    void regexOnNullValueDoesNotFire() {
        assertNull(check(params(Map.of("regex", "\\d+")), Value.nil()),
                "值为空时 regex 无从匹配，交由 notNull 负责");
    }

    @Test
    void invalidRegexReportsClearly() {
        Map<String, Object> p = params(Map.of("regex", "[unclosed"));
        RuntimeException ex = org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                () -> check(p, Value.of("x")));
        assertTrue(ex.getMessage() != null && ex.getMessage().contains("正则"), ex.getMessage());
    }

    // ---- 多个条件同时配 ----

    @Test
    void allConditionsCombined() {
        Map<String, Object> p = params(Map.of("notNull", true, "min", 0, "max", 99,
                "regex", "\\d+"));
        assertNull(check(p, Value.ofInt(50)));
        assertEquals("不能为空", check(p, Value.of("")));
        assertEquals("大于上限 99", check(p, Value.ofInt(100)));
    }

    // ---- onFail ----

    @Test
    void onFailDefaultsToRerollAndIsCaseInsensitive() {
        assertEquals("reroll", FieldChecks.onFail(Map.of()));
        assertEquals("reroll", FieldChecks.onFail(params(Map.of())));
        assertEquals("MARK", "mark".equals(FieldChecks.onFail(params(Map.of("onFail", "MARK"))))
                ? "MARK" : FieldChecks.onFail(params(Map.of("onFail", "MARK"))));
        assertEquals("error", FieldChecks.onFail(params(Map.of("onFail", " Error "))));
    }
}
