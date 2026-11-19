package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.Rng;
import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.List;

/** 手机号生成器：11 位，常见号段前缀 + 随机后缀。 */
public final class PhoneGenerator implements Generator {

    private static final List<String> PREFIXES = List.of(
            "130", "131", "132", "133", "134", "135", "136", "137", "138", "139",
            "150", "151", "152", "153", "155", "156", "157", "158", "159",
            "170", "176", "177", "178", "180", "181", "182", "183", "184", "185",
            "186", "187", "188", "189", "199");

    @Override
    public String type() {
        return "phone";
    }

    @Override
    public Value generate(GenContext ctx) {
        Rng rng = ctx.rng();
        String prefix = Options.str(ctx, "prefix", null);
        if (prefix == null || prefix.isBlank()) {
            prefix = PREFIXES.get(rng.nextInt(0, PREFIXES.size()));
        }
        StringBuilder phone = new StringBuilder(prefix);
        while (phone.length() < 11) {
            phone.append(rng.nextInt(0, 10));
        }
        return Value.of(phone.toString());
    }

    @Override
    public List<ParamSpec> params() {
        return List.of(ParamSpec.text("prefix", "号段前缀（3 位，留空随机）", ""));
    }
}
