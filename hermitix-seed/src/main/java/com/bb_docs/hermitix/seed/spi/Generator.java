package com.bb_docs.hermitix.seed.spi;

import com.bb_docs.hermitix.seed.spi.model.ParamSpec;
import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.List;

/** 字段生成器插件：产出一个字段的值。 */
public interface Generator {

    /** 类型标识，脚本里用 {@code type: "xxx"} 引用。 */
    String type();

    /** 生成一个值；必须是纯函数（见 docs/11 §4）。 */
    Value generate(GenContext ctx);

    /** 自描述可配置参数，供 GUI/Web 生成表单（见 docs/17 §5）。默认无可配置项。 */
    default List<ParamSpec> params() {
        return List.of();
    }
}
