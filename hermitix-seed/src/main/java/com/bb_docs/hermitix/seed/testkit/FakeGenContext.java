package com.bb_docs.hermitix.seed.testkit;

import com.bb_docs.hermitix.seed.kernel.DefaultRng;
import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Rng;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 契约测试用的 {@link GenContext} 实现（见 docs/13 §6）：可指定行号、字段参数、
 * 字典取值与关联取值，便于对任意生成器做纯函数性与独立性断言。
 */
public final class FakeGenContext implements GenContext {

    private final String entity;
    private final String field;
    private final long rowIndex;
    private final long globalIndex;
    private final Map<String, Object> options;
    private final Map<String, Value> fields;
    private final Map<String, List<String>> dicts;
    private final Map<String, Value> refs;
    private final Map<String, String> params;
    private final long runSeed;

    public FakeGenContext(String entity, String field, long rowIndex, Map<String, Object> options) {
        this(entity, field, rowIndex, rowIndex, options, Map.of(), Map.of(), Map.of(), Map.of(), 20261108L);
    }

    private FakeGenContext(String entity, String field, long rowIndex, long globalIndex,
                           Map<String, Object> options, Map<String, Value> fields,
                           Map<String, List<String>> dicts, Map<String, Value> refs,
                           Map<String, String> params, long runSeed) {
        this.entity = entity;
        this.field = field;
        this.rowIndex = rowIndex;
        this.globalIndex = globalIndex;
        this.options = options == null ? Map.of() : Map.copyOf(options);
        this.fields = fields;
        this.dicts = dicts;
        this.refs = refs;
        this.params = params;
        this.runSeed = runSeed;
    }

    /** 同参数、指定实体/字段/行号的副本。 */
    public FakeGenContext at(String newEntity, String newField, long newRowIndex) {
        return new FakeGenContext(newEntity, newField, newRowIndex, newRowIndex, options, fields,
                dicts, refs, params, runSeed);
    }

    public FakeGenContext withDict(String name, List<String> values) {
        Map<String, List<String>> next = new LinkedHashMap<>(dicts);
        next.put(name, values);
        return new FakeGenContext(entity, field, rowIndex, globalIndex, options, fields, next,
                refs, params, runSeed);
    }

    public FakeGenContext withRef(String refEntity, String refField, long refRow, Value value) {
        Map<String, Value> next = new LinkedHashMap<>(refs);
        next.put(refEntity + "." + refField + "@" + refRow, value);
        return new FakeGenContext(entity, field, rowIndex, globalIndex, options, fields, dicts,
                next, params, runSeed);
    }

    @Override
    public long rowIndex() {
        return rowIndex;
    }

    @Override
    public long globalIndex() {
        return globalIndex;
    }

    @Override
    public Value field(String name) {
        Value value = fields.get(name);
        if (value == null) {
            throw new IllegalArgumentException("契约上下文未提供字段：" + name);
        }
        return value;
    }

    @Override
    public String param(String name) {
        String value = params.get(name);
        if (value == null) {
            throw new IllegalArgumentException("契约上下文未提供参数：" + name);
        }
        return value;
    }

    @Override
    public Rng rng() {
        return DefaultRng.of(runSeed, entity, field, rowIndex, "value");
    }

    @Override
    public Value ref(String refEntity, String refField, long refRow) {
        Value value = refs.get(refEntity + "." + refField + "@" + refRow);
        if (value == null) {
            throw new IllegalArgumentException("契约上下文未提供关联取值："
                    + refEntity + "." + refField + "@" + refRow);
        }
        return value;
    }

    @Override
    public List<String> dict(String name) {
        List<String> values = dicts.get(name);
        if (values == null) {
            throw new IllegalArgumentException("契约上下文未提供字典：" + name);
        }
        return values;
    }

    @Override
    public Map<String, Object> options() {
        return options;
    }
}
