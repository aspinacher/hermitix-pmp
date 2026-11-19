package com.bb_docs.hermitix.seed.kernel;

import com.bb_docs.hermitix.seed.kernel.DefaultRng;
import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Rng;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.List;
import java.util.Map;

/** {@link GenContext} 的默认实现：每个字段求值创建一个，共享本行的 {@link RowState}。 */
final class GenContextImpl implements GenContext {

    private final RowState state;
    private final String field;
    private final Map<String, Object> options;
    private final String purpose;

    GenContextImpl(RowState state, String field, Map<String, Object> options, String purpose) {
        this.state = state;
        this.field = field;
        this.options = options;
        this.purpose = purpose;
    }

    @Override
    public long rowIndex() {
        return state.rowIndex;
    }

    @Override
    public long globalIndex() {
        return state.globalIndex;
    }

    @Override
    public Value field(String name) {
        Value v = state.evaluated.get(name);
        if (v == null) {
            throw new IllegalArgumentException(
                    "引用未定义或尚未求值的字段：" + name + "（实体 " + state.entity + "）");
        }
        return v;
    }

    @Override
    public String param(String name) {
        String v = state.params.get(name);
        if (v == null) {
            throw new IllegalArgumentException("未声明的参数：" + name);
        }
        return v;
    }

    @Override
    public Rng rng() {
        return DefaultRng.of(state.runSeed, state.entity, field, state.rowIndex, purpose);
    }

    @Override
    public Value ref(String entity, String field, long rowIndex) {
        if (state.refResolver == null) {
            throw new UnsupportedOperationException("当前引擎未启用关联解析");
        }
        return state.refResolver.resolve(entity, field, rowIndex, state.depth);
    }

    @Override
    public List<String> dict(String name) {
        List<String> values = state.dictResolver == null ? null : state.dictResolver.resolve(name);
        if (values == null) {
            throw new IllegalArgumentException("引用未声明的字典：" + name
                    + "（实体 " + state.entity + "，字段 " + field + "）");
        }
        return values;
    }

    @Override
    public Map<String, Object> options() {
        return options;
    }
}
