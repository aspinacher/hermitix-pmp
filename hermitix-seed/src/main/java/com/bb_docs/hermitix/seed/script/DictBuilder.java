package com.bb_docs.hermitix.seed.script;

import com.bb_docs.hermitix.seed.spi.model.DictDef;

import java.util.List;

/**
 * DSL 字典构建器：{@code dict("机构号") { from "inline"; values [...] }} 闭包的委托对象。
 *
 * <p>用方法调用（{@code from "inline"}）而非具名参数，避免 Groovy 具名参数的实参错位。
 */
public final class DictBuilder {

    private final String name;
    private String source = "inline";
    private List<String> values = List.of();
    private String path;

    DictBuilder(String name) {
        this.name = name;
    }

    public void from(String source) {
        this.source = source;
    }

    public void values(List<Object> values) {
        this.values = values.stream().map(String::valueOf).toList();
    }

    /** 变长形式，支持脚本写 {@code values "金卡", "银卡"}（`values [...]` 会被 Groovy 当下标）。 */
    public void values(Object... values) {
        this.values = java.util.Arrays.stream(values).map(String::valueOf).toList();
    }

    public void path(String path) {
        this.path = path;
    }

    DictDef build() {
        return new DictDef(name, source, values, path);
    }
}
