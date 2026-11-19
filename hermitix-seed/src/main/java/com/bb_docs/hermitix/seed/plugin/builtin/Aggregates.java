package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * 汇总累加器：笔数与指定字段合计（见 docs/12 §5）。
 *
 * <p>字段拼错或选成非数字字段时**必须报错**，不能悄悄跳过：否则尾行合计会少算一项，
 * 而产物看起来完全正常（行数对、格式对），这种错误只能靠人工对账发现。
 */
final class Aggregates {

    private final Set<String> sumFields;
    private final Map<String, BigDecimal> sums = new HashMap<>();
    private long count;

    Aggregates(Set<String> sumFields) {
        this.sumFields = sumFields;
    }

    void accept(RowData row) {
        count++;
        for (String field : sumFields) {
            BigDecimal value = toDecimal(field, row.value(field));
            sums.merge(field, value, BigDecimal::add);
        }
    }

    long count() {
        return count;
    }

    Map<String, BigDecimal> sums() {
        return sums;
    }

    /**
     * 取字段值并转成 Decimal；转不了就**明确报错**。
     *
     * <p>早先是「转不了返回 null、调用方跳过」，那会让 {@code sum:字段名} 拼错时
     * **静默少算一项**——尾行合计缺一块，而产物行数、格式都正常，
     * 只能靠人工对账才能发现。现在直接把字段名与行号带进取抛出来。
     */
    private static BigDecimal toDecimal(String field, Value v) {
        if (v == null || v.raw() == null) {
            throw new IllegalArgumentException("尾行 sum:" + field + " 取到空值，无法合计"
                    + "（字段名可能拼错，或该行没能算出值）");
        }
        if (v.raw() instanceof BigDecimal d) {
            return d;
        }
        try {
            return new BigDecimal(String.valueOf(v.raw()));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("尾行 sum:" + field + " 的值不是数字：["
                    + v.raw() + "]，无法合计（该字段可能选错）");
        }
    }
}
