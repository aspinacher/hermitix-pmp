package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.List;

/**
 * 关联引用生成器：按行号映射，取其它实体某行的字段值（见 docs/02）。
 *
 * <p>参数：{@code from}（源实体）、{@code field}（源字段）、
 * {@code by}（映射，如 {@code "mod(1000)"} / {@code "div(5)"} / {@code "oneToOne"}）。
 */
public final class RefGenerator implements Generator {

    @Override
    public String type() {
        return "ref";
    }

    @Override
    public Value generate(GenContext ctx) {
        String from = Options.str(ctx, "from", null);
        String field = Options.str(ctx, "field", null);
        if (from == null || field == null) {
            throw new IllegalArgumentException("ref 生成器需要 from 与 field 参数：" + ctx.options());
        }
        long target = Mappings.apply(Options.str(ctx, "by", "oneToOne"), ctx.rowIndex(), ctx.rng());
        return ctx.ref(from, field, target);
    }

    /**
     * 三个参数都是必填/常用，此前完全没声明。
     *
     * <p>{@code from}/{@code field} 给不出下拉（有哪些实体是**整个脚本**的事），
     * 故 TEXT；映射 {@code by} 给常用取值做枚举，其余写法（{@code mod(1000)} 之类）
     * 用户仍可直接敲——表单只是方便，不是限制。
     */
    @Override
    public List<ParamSpec> params() {
        return List.of(
                ParamSpec.text("from", "源实体名（必填）", ""),
                ParamSpec.text("field", "源字段名（必填）", ""),
                ParamSpec.enumOf("by", "关联映射",
                        List.of("oneToOne", "mod", "div", "fixed", "randomIn"), "oneToOne"));
    }
}
