package com.bb_docs.hermitix.seed.spi.model;

import java.util.List;

/**
 * 字典声明（见 docs/09 §2）：一份可选值集合，供 {@code dict} 生成器按行号取值。
 *
 * @param name   字典名
 * @param source 来源：{@code "inline"}（值内联）或 {@code "file"}（从文件读）
 * @param values 内联值（{@code source=inline} 时有效）
 * @param path   文件路径（{@code source=file} 时有效）
 */
public record DictDef(String name, String source, List<String> values, String path) {

    public DictDef {
        values = values == null ? List.of() : List.copyOf(values);
    }

    public static DictDef inline(String name, List<String> values) {
        return new DictDef(name, "inline", values, null);
    }

    public static DictDef file(String name, String path) {
        return new DictDef(name, "file", List.of(), path);
    }
}
