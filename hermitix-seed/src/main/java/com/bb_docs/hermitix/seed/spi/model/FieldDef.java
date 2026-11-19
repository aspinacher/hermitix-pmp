package com.bb_docs.hermitix.seed.spi.model;

import java.util.Map;

/**
 * 字段声明：只描述「值怎么生成」（逻辑），不含物理列位置（物理位置由输出端的
 * column 负责，见 docs/24 §4）。
 *
 * @param name   字段名
 * @param type   生成器标识，如 {@code "seq"} / {@code "idcard"} / {@code "custom"}
 * @param params 生成器参数与修饰器参数（nullable / unique / edge / check 等）
 */
public record FieldDef(String name, String type, Map<String, Object> params) {

    public FieldDef {
        params = params == null ? Map.of() : Map.copyOf(params);
    }
}
