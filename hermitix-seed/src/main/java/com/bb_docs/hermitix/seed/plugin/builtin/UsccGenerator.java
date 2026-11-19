package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.Rng;
import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.List;

/**
 * 统一社会信用代码生成器：18 位 = 登记管理部门(1) + 机构类别(1) + 行政区划(6)
 * + 组织机构代码(9) + **校验码**(1)，校验按 GB 32100-2015。
 */
public final class UsccGenerator implements Generator {

    /** 代码字符集：31 位（不含 I、O、S、V、Z）。 */
    static final String CODE_CHARS = "0123456789ABCDEFGHJKLMNPQRTUWXY";
    private static final int[] WEIGHTS = {1, 3, 9, 27, 19, 26, 16, 17, 20, 29, 25, 13, 8, 24, 10, 30, 28};

    @Override
    public String type() {
        return "uscc";
    }

    @Override
    public Value generate(GenContext ctx) {
        Rng rng = ctx.rng();
        StringBuilder code = new StringBuilder();
        code.append('9');                                       // 登记管理部门：工商
        code.append(rng.nextInt(1, 4));                         // 机构类别
        code.append(String.format("%06d", rng.nextInt(100000, 1000000)));   // 行政区划
        for (int i = 0; i < 9; i++) {                            // 组织机构代码
            code.append(CODE_CHARS.charAt(rng.nextInt(0, CODE_CHARS.length())));
        }
        return Value.of(code + String.valueOf(checkDigit(code.toString())));
    }

    /** GB 32100-2015 校验码：加权求和后按 31 取模。 */
    static char checkDigit(String body17) {
        int sum = 0;
        for (int i = 0; i < 17; i++) {
            sum += CODE_CHARS.indexOf(body17.charAt(i)) * WEIGHTS[i];
        }
        int remainder = sum % 31;
        return CODE_CHARS.charAt(remainder == 0 ? 0 : 31 - remainder);
    }

    /**
     * **无可配置参数**：行政区划、机构类别都是随机生成的。
     *
     * <p>早先这里声明过 {@code region}（「行政区划（6 位，留空随机）」），
     * 但 {@link #generate} 从不读它——表单上画个输入框，用户填了毫无作用，
     * 比没有输入框更糟（那至少不会骗人）。已删除该声明。
     */
    @Override
    public List<ParamSpec> params() {
        return List.of();
    }
}
