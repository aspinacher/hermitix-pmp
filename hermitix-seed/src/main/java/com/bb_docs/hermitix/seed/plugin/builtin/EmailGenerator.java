package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.Rng;
import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.List;

/** 邮箱生成器：随机本地部分 + 常见域名。 */
public final class EmailGenerator implements Generator {

    private static final List<String> DOMAINS =
            List.of("qq.com", "163.com", "126.com", "gmail.com", "outlook.com", "foxmail.com");
    private static final String LOCAL_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789";

    @Override
    public String type() {
        return "email";
    }

    @Override
    public Value generate(GenContext ctx) {
        Rng rng = ctx.rng();
        int length = rng.nextInt(6, 12);
        StringBuilder local = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            local.append(LOCAL_CHARS.charAt(rng.nextInt(0, LOCAL_CHARS.length())));
        }
        String domain = Options.str(ctx, "domain", null);
        if (domain == null || domain.isBlank()) {
            domain = DOMAINS.get(rng.nextInt(0, DOMAINS.size()));
        }
        return Value.of(local + "@" + domain);
    }

    @Override
    public List<ParamSpec> params() {
        return List.of(ParamSpec.text("domain", "邮箱域名（留空随机）", ""));
    }
}
