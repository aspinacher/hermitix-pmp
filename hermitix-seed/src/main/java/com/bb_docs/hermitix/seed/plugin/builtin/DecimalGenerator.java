package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/** 小数生成器：在 {@code [min, max]} 内确定性随机，保留 {@code scale} 位小数。 */
public final class DecimalGenerator implements Generator {

    @Override
    public String type() {
        return "decimal";
    }

    @Override
    public Value generate(GenContext ctx) {
        double min = Options.dbl(ctx, "min", 0d);
        double max = Options.dbl(ctx, "max", 1000d);
        int scale = Options.integer(ctx, "scale", 2);
        if (max < min) {
            throw new IllegalArgumentException("decimal 生成器 min > max：" + ctx.options());
        }
        double d = ctx.rng().nextDouble(min, max);
        BigDecimal value = BigDecimal.valueOf(d).setScale(scale, RoundingMode.HALF_UP);
        return Value.ofDecimal(value);
    }

    /** 区间与小数位都要配（{@code GeneratorCatalog} 早写着「可配小数位」）。 */
    @Override
    public List<ParamSpec> params() {
        return List.of(
                ParamSpec.text("min", "最小值", "0"),
                ParamSpec.text("max", "最大值", "1000"),
                ParamSpec.integer("scale", "小数位数", 2));
    }
}
