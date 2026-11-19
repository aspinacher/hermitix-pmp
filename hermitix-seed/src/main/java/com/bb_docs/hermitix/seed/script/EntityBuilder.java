package com.bb_docs.hermitix.seed.script;

import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.FieldDef;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * DSL 实体构建器：{@code dataset("x") { rows/field/output }} 闭包的委托对象。
 *
 * <p>注意：Groovy 会把具名参数收集成 Map 并放在**第一个**形参，因此脚本里写
 * {@code field "订单号", type: "seq", width: 6} 会映射到 {@code field(Map, String)}。
 */
public final class EntityBuilder {

    private final String name;
    private long rows;
    private final List<FieldDef> fields = new ArrayList<>();
    private final List<OutputDef> outputs = new ArrayList<>();

    EntityBuilder(String name) {
        this.name = name;
    }

    public void rows(long n) {
        this.rows = n;
    }

    public void field(Map<String, Object> params, String fieldName) {
        Object type = params.get("type");
        if (type == null) {
            throw new IllegalArgumentException("字段缺少 type：" + fieldName);
        }
        Map<String, Object> options = new LinkedHashMap<>(params);
        options.remove("type");
        fields.add(new FieldDef(fieldName, String.valueOf(type), options));
    }

    public void output(Map<String, Object> params, String outputName) {
        Object sink = params.get("sink");
        if (sink == null) {
            throw new IllegalArgumentException("输出缺少 sink：" + outputName);
        }
        Map<String, Object> options = new LinkedHashMap<>(params);
        options.remove("sink");
        Object path = options.remove("path");
        outputs.add(new OutputDef(outputName, String.valueOf(sink),
                path == null ? null : String.valueOf(path), options));
    }

    EntityDef build() {
        return new EntityDef(name, rows, fields, outputs);
    }
}
