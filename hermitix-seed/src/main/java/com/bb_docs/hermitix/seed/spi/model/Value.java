package com.bb_docs.hermitix.seed.spi.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 一个字段的值：逻辑类型 + 原始数据。{@code raw} 为 {@code null} 表示空值。
 *
 * <p>{@code text} 是**呈现形态**（写文件/预览时用），可与 {@code raw} 的默认
 * {@code toString()} 不同——目前只有日期需要：逻辑类型必须是 {@link FieldType#DATE}
 * 才能让 JDBC/Excel 输出端按日期列写入，而呈现形态仍是脚本里 {@code format} 指定的样子。
 *
 * @param type 逻辑类型（决定各输出端如何绑定，见 docs/16 §3）
 * @param raw  原始值；{@code null} 表示空值
 * @param text 呈现文本；{@code null} 表示取 {@code raw} 的 {@code toString()}
 */
public record Value(FieldType type, Object raw, String text) {

    public Value(FieldType type, Object raw) {
        this(type, raw, null);
    }

    public static Value of(String s) {
        return new Value(FieldType.STRING, s);
    }

    public static Value ofInt(long n) {
        return new Value(FieldType.INT, n);
    }

    public static Value ofDecimal(BigDecimal d) {
        return new Value(FieldType.DECIMAL, d);
    }

    public static Value ofDate(LocalDate d) {
        return new Value(FieldType.DATE, d);
    }

    /** 日期值：逻辑类型为 DATE，呈现文本由 {@code format} 决定。 */
    public static Value ofDate(LocalDate d, String format) {
        return new Value(FieldType.DATE, d, d.format(DateTimeFormatter.ofPattern(format)));
    }

    public static Value ofDateTime(LocalDateTime d) {
        return new Value(FieldType.DATETIME, d);
    }

    public static Value ofBoolean(boolean b) {
        return new Value(FieldType.BOOLEAN, b);
    }

    /** 空值。 */
    public static Value nil() {
        return new Value(null, null);
    }

    public boolean isNull() {
        return raw == null;
    }

    /** 以文本形式呈现（空值返回 {@code null}）。 */
    public String asText() {
        if (raw == null) {
            return text;
        }
        return text != null ? text : raw.toString();
    }
}
