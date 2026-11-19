package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.List;

/** 流水号/序号生成器：{@code prefix + 定宽序号}，序号 = start + 行号 × step。 */
public final class SeqGenerator implements Generator {

    @Override
    public String type() {
        return "seq";
    }

    @Override
    public Value generate(GenContext ctx) {
        String prefix = Options.str(ctx, "prefix", "");
        int width = Options.integer(ctx, "width", 0);
        long start = Options.lng(ctx, "start", 1);
        long step = Options.lng(ctx, "step", 1);
        long n = start + ctx.rowIndex() * step;
        String s = Long.toString(n);
        if (width > s.length()) {
            s = "0".repeat(width - s.length()) + s;
        }
        return Value.of(prefix + s);
    }

    /**
     * 四个参数全在 {@link #generate} 里读取，但**曾经一个都没声明**——
     * 于是 GUI/Web 的字段表单上，「序号」这一项是空的：用户没法配前缀与宽度，
     * 虽然 {@code GeneratorCatalog} 的说明早就写着「可配前缀/宽度/起始/步长」。
     *
     * <p>这正是 {@code params()} 自描述的意义：表单由它生成（见
     * {@code WebServer} 的 /api/generators），
     * 漏声明 = 漏功能，而且不报错。
     */
    @Override
    public List<ParamSpec> params() {
        return List.of(
                ParamSpec.text("prefix", "流水号前缀", ""),
                ParamSpec.integer("width", "定宽补零位数（0=不补）", 0),
                ParamSpec.integer("start", "起始序号（第 0 行的值）", 1),
                ParamSpec.integer("step", "步长（每行进几位）", 1));
    }
}
