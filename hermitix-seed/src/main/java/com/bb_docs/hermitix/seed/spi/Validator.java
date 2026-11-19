package com.bb_docs.hermitix.seed.spi;

import com.bb_docs.hermitix.seed.spi.model.ValidatorContext;
import com.bb_docs.hermitix.seed.spi.model.Value;

/** 校验器插件：对字段值做自定义校验（见 docs/09 §3.3）。 */
public interface Validator {

    /** 校验器标识。 */
    String name();

    /** 校验通过返回 {@code null}，否则返回中文失败原因。 */
    String validate(ValidatorContext ctx, Value value);
}
