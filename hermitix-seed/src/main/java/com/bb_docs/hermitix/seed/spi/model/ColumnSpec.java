package com.bb_docs.hermitix.seed.spi.model;

/**
 * 定长输出中一个字段的物理列位置（见 docs/12 §2、docs/24 §6）。
 *
 * <p>逻辑字段（{@link FieldDef}）负责「值怎么生成」，本类型负责「值放在哪、怎么呈现」。
 *
 * @param field        字段名（对应 {@link FieldDef#name()}）
 * @param at           字节偏移；{@code < 0} 表示按声明顺序自动排在上一列之后
 * @param len          字节宽度
 * @param align        对齐方式
 * @param pad          填充符
 * @param format       序列化格式（如金额 {@code "0.00"}），可为 {@code null}
 * @param impliedScale 隐含小数点位数；{@code > 0} 时数值不带小数点、末位为小数
 */
public record ColumnSpec(String field, int at, int len, Align align, char pad, String format, int impliedScale) {

    public enum Align {
        LEFT, RIGHT
    }

    /** 左对齐、空格填充（常用于字符）。 */
    public static ColumnSpec leftText(String field, int at, int len) {
        return new ColumnSpec(field, at, len, Align.LEFT, ' ', null, 0);
    }

    /** 右对齐、0 填充（常用于数字）。 */
    public static ColumnSpec rightZero(String field, int at, int len) {
        return new ColumnSpec(field, at, len, Align.RIGHT, '0', null, 0);
    }
}
