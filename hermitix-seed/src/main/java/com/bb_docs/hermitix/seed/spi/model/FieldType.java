package com.bb_docs.hermitix.seed.spi.model;

/** 字段的逻辑类型（与具体输出端的目标类型解耦，映射见 docs/16 §3）。 */
public enum FieldType {
    STRING,
    INT,
    DECIMAL,
    DATE,
    DATETIME,
    BOOLEAN,
    BINARY,
    JSON
}
