package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.Rng;
import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.time.LocalDate;
import java.util.List;

/**
 * 身份证号生成器：18 位 = 地区码(6) + 出生日期(8) + 顺序码(3) + **校验位**(1)。
 * 校验位按 GB 11643 计算，因此产出的号码能通过校验。
 */
public final class IdCardGenerator implements Generator {

    private static final int[] WEIGHTS = {7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2};
    private static final char[] CHECKS = "10X98765432".toCharArray();

    /** 一组真实地区码（前 6 位）。 */
    private static final List<String> REGIONS = List.of(
            "110101", "110105", "110108", "120101", "120104", "310101", "310104", "310115",
            "440103", "440104", "440305", "330102", "330106", "330108", "510107",
            "320102", "320105", "370102", "420106", "430104");

    @Override
    public String type() {
        return "idcard";
    }

    @Override
    public Value generate(GenContext ctx) {
        Rng rng = ctx.rng();   // 一个字段只取一次随机流
        String region = Options.str(ctx, "region", null);
        if (region == null || region.isBlank()) {
            region = REGIONS.get(rng.nextInt(0, REGIONS.size()));
        }
        LocalDate from = LocalDate.parse(Options.str(ctx, "from", "1960-01-01"));
        LocalDate to = LocalDate.parse(Options.str(ctx, "to", "2005-12-31"));
        long span = to.toEpochDay() - from.toEpochDay() + 1;
        LocalDate birth = LocalDate.ofEpochDay(from.toEpochDay() + rng.nextLong(0, span));

        int sequence = rng.nextInt(0, 500) * 2;                     // 偶数 → 女
        String gender = Options.str(ctx, "gender", "any");
        if (gender.equalsIgnoreCase("M") || gender.equals("男")) {
            sequence += 1;
        } else if (gender.equalsIgnoreCase("any")) {
            sequence += rng.nextInt(0, 2);
        }

        String body = region + String.format("%04d%02d%02d", birth.getYear(),
                birth.getMonthValue(), birth.getDayOfMonth()) + String.format("%03d", sequence);
        return Value.of(body + checkDigit(body));
    }

    /** GB 11643 校验位：前 17 位加权求和后模 11 映射。 */
    static char checkDigit(String body17) {
        int sum = 0;
        for (int i = 0; i < 17; i++) {
            sum += (body17.charAt(i) - '0') * WEIGHTS[i];
        }
        return CHECKS[sum % 11];
    }

    @Override
    public List<ParamSpec> params() {
        return List.of(
                ParamSpec.text("region", "地区码（6 位，留空随机）", ""),
                ParamSpec.text("from", "出生日期起", "1960-01-01"),
                ParamSpec.text("to", "出生日期止", "2005-12-31"),
                ParamSpec.enumOf("gender", "性别", List.of("any", "M", "F"), "any"));
    }
}
