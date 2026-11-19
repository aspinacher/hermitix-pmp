package com.bb_docs.hermitix.seed.spi;

import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.List;

/** 一行已求值的数据：实体 + 行号 + 按字段名有序的值。 */
public record RowData(String entity, long rowIndex, long globalIndex, List<NamedValue> values) {

    /** 字段名 + 值。 */
    public record NamedValue(String name, Value value) {
    }

    public RowData {
        values = List.copyOf(values);
    }

    /** 按字段名取值；不存在返回 {@code null}。 */
    public Value value(String name) {
        for (NamedValue nv : values) {
            if (nv.name().equals(name)) {
                return nv.value();
            }
        }
        return null;
    }
}
