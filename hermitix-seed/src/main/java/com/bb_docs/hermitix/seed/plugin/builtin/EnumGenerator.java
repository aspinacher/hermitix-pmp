package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.List;

/** 枚举生成器：从给定取值集合中按本字段确定性随机流挑一个。 */
public final class EnumGenerator implements Generator {

    @Override
    public String type() {
        return "enum";
    }

    @Override
    public Value generate(GenContext ctx) {
        List<String> values = Options.strList(ctx, "values");
        if (values.isEmpty()) {
            throw new IllegalArgumentException("enum 生成器缺少 values 参数：" + ctx.options());
        }
        int idx = ctx.rng().nextInt(0, values.size());
        return Value.of(values.get(idx));
    }

    /**
     * 取值集合是**必填**，且此前完全没声明——「枚举」在表单上没有输入框，
     * 但这个生成器没有 {@code values} 根本跑不起来。
     *
     * <p>声明为 TEXT 而非专用列表控件：{@link Options#strList} 同时接受
     * {@code List} 与逗号分隔字符串，TEXT + 「逗号分隔」说明即可覆盖两种写法，
     * 不必为此扩 {@code ParamSpec.Kind}。
     */
    @Override
    public List<ParamSpec> params() {
        return List.of(ParamSpec.text("values", "取值集合（逗号分隔）", ""));
    }
}
