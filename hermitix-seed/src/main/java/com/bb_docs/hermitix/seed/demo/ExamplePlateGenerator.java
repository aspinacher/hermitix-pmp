package com.bb_docs.hermitix.seed.demo;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.Rng;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.List;

/**
 * 示例插件：车牌号生成器（演示第三方如何写一个合规的生成器）。
 *
 * <p>要点：<b>纯函数</b>（只用行号派生的 {@code ctx.rng()}，不用系统时钟/全局随机）、
 * <b>随机流只取一次</b>（多次调用 {@code ctx.rng()} 会各自重新派生、导致重复字符）。
 */
public final class ExamplePlateGenerator implements Generator {

    private static final List<String> PROVINCES = List.of("京", "沪", "粤", "浙", "苏");
    private static final String LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final String DIGITS = "0123456789";

    @Override
    public String type() {
        return "plate";
    }

    @Override
    public Value generate(GenContext ctx) {
        Rng rng = ctx.rng();   // 只取一次
        StringBuilder plate = new StringBuilder();
        plate.append(PROVINCES.get(rng.nextInt(0, PROVINCES.size())));
        plate.append(LETTERS.charAt(rng.nextInt(0, LETTERS.length())));
        for (int i = 0; i < 5; i++) {
            plate.append(DIGITS.charAt(rng.nextInt(0, DIGITS.length())));
        }
        return Value.of(plate.toString());
    }
}
