package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.Rng;
import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.List;

/**
 * 银行卡号生成器：常用 BIN + 随机位 + **Luhn 校验位**，因此产出的卡号能通过 Luhn 校验。
 */
public final class BankCardGenerator implements Generator {

    private static final List<String> BINS = List.of(
            "622202", "622848", "621661", "622588", "622262",
            "621226", "621700", "621799", "622150", "622320");

    @Override
    public String type() {
        return "bankcard";
    }

    @Override
    public Value generate(GenContext ctx) {
        Rng rng = ctx.rng();
        String bin = Options.str(ctx, "bin", null);
        if (bin == null || bin.isBlank()) {
            bin = BINS.get(rng.nextInt(0, BINS.size()));
        }
        int length = Options.integer(ctx, "length", 19);
        StringBuilder body = new StringBuilder(bin);
        while (body.length() < length - 1) {
            body.append(rng.nextInt(0, 10));
        }
        String digits = body.toString();
        return Value.of(digits + luhn(digits));
    }

    /** Luhn 校验位（模 10）。 */
    static char luhn(String digits) {
        int sum = 0;
        boolean doubleIt = true;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int digit = digits.charAt(i) - '0';
            if (doubleIt) {
                digit *= 2;
                if (digit > 9) {
                    digit -= 9;
                }
            }
            doubleIt = !doubleIt;
            sum += digit;
        }
        return (char) ('0' + (10 - sum % 10) % 10);
    }

    @Override
    public List<ParamSpec> params() {
        return List.of(
                ParamSpec.text("bin", "卡 BIN（留空随机）", ""),
                ParamSpec.integer("length", "卡号长度", 19));
    }
}
