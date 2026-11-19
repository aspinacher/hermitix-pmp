package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.List;

/** 整数生成器：在 {@code [min, max]} 内确定性随机。 */
public final class IntGenerator implements Generator {

    @Override
    public String type() {
        return "int";
    }

    @Override
    public Value generate(GenContext ctx) {
        long min = Options.lng(ctx, "min", 0);
        long max = Options.lng(ctx, "max", 100);
        if (max < min) {
            throw new IllegalArgumentException("int 生成器 min > max：" + ctx.options());
        }
        return Value.ofInt(ctx.rng().nextLong(min, max + 1));
    }

    /** 区间要能配：否则表单上「整数」一项是空的，用户只能改脚本。 */
    @Override
    public List<ParamSpec> params() {
        return List.of(
                ParamSpec.text("min", "最小值", "0"),
                ParamSpec.text("max", "最大值", "100"));
    }
}
