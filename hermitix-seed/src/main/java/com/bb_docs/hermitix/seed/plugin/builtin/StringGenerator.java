package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.Rng;
import com.bb_docs.hermitix.seed.spi.model.Value;

/** 字符串生成器：随机长度的字母数字串。 */
public final class StringGenerator implements Generator {

    private static final String ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

    @Override
    public String type() {
        return "str";
    }

    @Override
    public Value generate(GenContext ctx) {
        int min = Options.integer(ctx, "minLen", 1);
        int max = Options.integer(ctx, "maxLen", 8);
        if (max < min) {
            throw new IllegalArgumentException("str 生成器 minLen > maxLen：" + ctx.options());
        }
        // 只取一次随机流；多次调用 ctx.rng() 会各自重新派生，导致重复字符
        Rng rng = ctx.rng();
        int len = rng.nextInt(min, max + 1);
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(ALPHABET.charAt(rng.nextInt(0, ALPHABET.length())));
        }
        return Value.of(sb.toString());
    }

    @Override
    public java.util.List<com.bb_docs.hermitix.seed.spi.model.ParamSpec> params() {
        return java.util.List.of(
                com.bb_docs.hermitix.seed.spi.model.ParamSpec.integer("minLen", "最短长度", 1),
                com.bb_docs.hermitix.seed.spi.model.ParamSpec.integer("maxLen", "最长长度", 8));
    }
}
