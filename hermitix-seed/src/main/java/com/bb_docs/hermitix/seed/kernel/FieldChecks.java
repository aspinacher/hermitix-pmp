package com.bb_docs.hermitix.seed.kernel;

import com.bb_docs.hermitix.seed.spi.model.Value;

import java.math.BigDecimal;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 字段级校验与失败策略（见 docs/09 §3.1）。
 *
 * <p>只实现**纯函数式**校验（仅依赖值本身）：{@code notNull} / {@code min} / {@code max} /
 * {@code regex}。它们不依赖生成顺序，因此与「取值池惰性重算」相容、可复现。
 * （{@code unique} 需按行号编码实现，见 docs/02 §5.5，暂不在此处做。）
 */
final class FieldChecks {

    private FieldChecks() {
    }

    /** 产出**数值**的生成器类型；这些字段上配 min/max 才有意义。 */
    private static final java.util.Set<String> NUMERIC_TYPES = java.util.Set.of(
            "int", "decimal");

    /**
     * 配置期就能判的错：{@code min}/{@code max} 配在了非数值字段上。
     *
     * <p>返回中文原因，没问题返回 {@code null}。
     *
     * <p>这是运行期那条 {@link #check} 抛错的**提前版**。之所以要单独开一个入口：
     * {@code check(params, value)} 需要一个真实值才能判断「是不是数字」，
     * 而校验器在**静态阶段**没有值——只有字段的生成器类型。
     * 于是「min/max 误用在文本字段上」此前只能等跑到那一行才炸，
     * 批次已经跑了一半（实测 {@code check} 命令 rc=0，{@code run} 才报）。
     *
     * <p>注意这里与运行期用**同一套判定口径**（哪些类型算数值），
     * 否则会出现「check 说没问题、run 说有问题」——那比没有这道检查更糟。
     */
    static String configError(String generatorType, Map<String, Object> fieldParams) {
        Map<?, ?> c = checkMap(fieldParams);
        if (c == null) {
            return null;
        }
        if (NUMERIC_TYPES.contains(generatorType)) {
            return null;
        }
        // 配了 min/max 却不在数值生成器上：静态阶段即可定罪
        if (c.get("min") != null || c.get("max") != null) {
            return "min/max 只对数值字段（int/decimal）有效，字段类型 "
                    + generatorType + " 不是数值型（请去掉 min/max，或改用 regex）";
        }
        return null;
    }

    private static Map<?, ?> checkMap(Map<String, Object> params) {
        Object check = params.get("check");
        return check instanceof Map<?, ?> m ? m : null;
    }

    /** 校验通过返回 {@code null}，否则返回中文失败原因。 */
    static String check(Map<String, Object> params, Value value) {
        Map<?, ?> c = checkMap(params);
        if (c == null) {
            return null;
        }
        String text = value == null ? null : value.asText();
        if (truthy(c.get("notNull")) && (text == null || text.isBlank())) {
            // isBlank 而非 isEmpty：定长/CSV 里塞满空格的字段等于没有内容，
            // 早先用 isEmpty 会让 "   " 蒙混过关——看着有值，实际是空的。
            return "不能为空";
        }
        if (hasNumericBound(c) && !isNumeric(value)) {
            // min/max 只在数字上有意义。写在了文本字段上属配置错误，
            // 早先是 number() 返回 null 就整体跳过 min/max —— 静默无效，
            // 用户以为配了范围约束，实际从未生效（与图片背景色笔误同一类）。
            throw new IllegalArgumentException("字段校验的 min/max 只对数字字段有效，"
                    + "当前字段值 [" + text + "] 不是数字（请去掉 min/max，或改用 regex）");
        }
        BigDecimal num = number(value);
        if (num != null) {
            BigDecimal min = decimal(c.get("min"));
            if (min != null && num.compareTo(min) < 0) {
                return "小于下限 " + min.toPlainString();
            }
            BigDecimal max = decimal(c.get("max"));
            if (max != null && num.compareTo(max) > 0) {
                return "大于上限 " + max.toPlainString();
            }
        }
        Object regex = c.get("regex");
        if (regex != null && text != null) {
            Pattern pattern;
            try {
                pattern = Pattern.compile(String.valueOf(regex));
            } catch (PatternSyntaxException e) {
                throw new IllegalArgumentException("字段校验的正则无法编译：" + regex
                        + "（" + e.getMessage() + "）", e);
            }
            if (!pattern.matcher(text).matches()) {
                return "不匹配正则 " + regex;
            }
        }
        return null;
    }

    /** 配了 min 或 max 且**能解析出数值**才算「要求数字边界」。 */
    private static boolean hasNumericBound(Map<?, ?> c) {
        return decimal(c.get("min")) != null || decimal(c.get("max")) != null;
    }

    /** 值本身是数字（空值不算——交由 notNull 处理）。 */
    private static boolean isNumeric(Value v) {
        return number(v) != null;
    }

    /** 失败策略，默认 {@code reroll}（见 docs/09 §3.1）。 */
    static String onFail(Map<String, Object> params) {
        Map<?, ?> c = checkMap(params);
        Object v = c == null ? null : c.get("onFail");
        return v == null ? "reroll" : String.valueOf(v).trim().toLowerCase();
    }

    private static boolean truthy(Object v) {
        if (v == null) {
            return false;
        }
        if (v instanceof Boolean b) {
            return b;
        }
        return !"false".equalsIgnoreCase(String.valueOf(v).trim());
    }

    private static BigDecimal number(Value v) {
        if (v == null || v.raw() == null) {
            return null;
        }
        if (v.raw() instanceof BigDecimal d) {
            return d;
        }
        if (v.raw() instanceof Number n) {
            return new BigDecimal(n.toString());
        }
        return null;
    }

    private static BigDecimal decimal(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof BigDecimal d) {
            return d;
        }
        if (v instanceof Number n) {
            return new BigDecimal(n.toString());
        }
        try {
            return new BigDecimal(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
