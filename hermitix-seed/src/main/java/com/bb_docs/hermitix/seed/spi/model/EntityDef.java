package com.bb_docs.hermitix.seed.spi.model;

import java.util.List;

/**
 * 实体声明：一批同类数据（对应一张表或一个文件），含行数、字段与输出。
 * 一个实体只声明一次，多端产出用多个 {@link OutputDef}（见 docs/24 §5）。
 */
public record EntityDef(String name, long rows, List<FieldDef> fields, List<OutputDef> outputs) {

    public EntityDef {
        fields = List.copyOf(fields);
        outputs = outputs == null ? List.of() : List.copyOf(outputs);
    }
}
