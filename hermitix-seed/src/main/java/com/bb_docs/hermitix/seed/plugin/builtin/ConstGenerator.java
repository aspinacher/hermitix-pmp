package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.GenContext;
import com.bb_docs.hermitix.seed.spi.Generator;
import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.List;

/** 常量生成器：每行都取同一个常量（如固定标识、保留位）。 */
public final class ConstGenerator implements Generator {

    @Override
    public String type() {
        return "const";
    }

    @Override
    public Value generate(GenContext ctx) {
        return Value.of(Options.str(ctx, "value", ""));
    }

    /** 常量值本身当然该出现在表单上——此前「常量」一项在 GUI/Web 上没有输入框。 */
    @Override
    public List<ParamSpec> params() {
        return List.of(ParamSpec.text("value", "常量值", ""));
    }
}
