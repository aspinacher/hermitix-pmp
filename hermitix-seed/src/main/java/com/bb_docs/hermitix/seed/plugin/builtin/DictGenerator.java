package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.List;

/**
 * 字典生成器：从字典的可选值中取值（见 docs/09 §2）。
 *
 * <p>参数：{@code dict}（字典名）、{@code pick}（取法：{@code cycle} 默认 /
 * {@code random}）。默认「顺序取」{@code v[rowIndex % n]}，可**精确控制各值占比**；
 * {@code random} 走本字段的确定性随机流。
 */
public final class DictGenerator implements Generator {

    @Override
    public String type() {
        return "dict";
    }

    @Override
    public Value generate(GenContext ctx) {
        String name = Options.str(ctx, "dict", null);
        if (name == null) {
            throw new IllegalArgumentException("dict 生成器需要 dict 参数：" + ctx.options());
        }
        List<String> values = ctx.dict(name);
        if (values.isEmpty()) {
            throw new IllegalArgumentException("字典为空：" + name);
        }
        String pick = Options.str(ctx, "pick", "cycle");
        int index = switch (pick) {
            case "random" -> ctx.rng().nextInt(0, values.size());
            case "cycle" -> (int) (ctx.rowIndex() % values.size());
            default -> throw new IllegalArgumentException("无法识别的字典取法：" + pick);
        };
        return Value.of(values.get(index));
    }

    /**
     * {@code dict} 是必填、{@code pick} 决定占比控制方式，两者此前都没声明。
     *
     * <p>字典名这里给不出下拉（有哪些字典是**整个脚本**的事，单个生成器不知道），
     * 故声明为 TEXT；声明它的主要意义是让表单说明「这一项必填、填字典名」。
     */
    @Override
    public List<ParamSpec> params() {
        return List.of(
                ParamSpec.text("dict", "字典名（必填）", ""),
                ParamSpec.enumOf("pick", "取法", List.of("cycle", "random"), "cycle"));
    }
}
