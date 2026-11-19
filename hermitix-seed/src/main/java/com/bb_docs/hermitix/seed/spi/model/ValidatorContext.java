package com.bb_docs.hermitix.seed.spi.model;

import java.util.Map;

/** 校验上下文（见 docs/09 §3.3）。 */
public record ValidatorContext(String entity, long rowIndex, String field, Map<String, Object> params) {

    public ValidatorContext {
        params = params == null ? Map.of() : Map.copyOf(params);
    }
}
