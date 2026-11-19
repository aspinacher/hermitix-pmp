package com.bb_docs.hermitix.seed.spi.model;

import java.util.Map;

/** 命名占位符求值上下文（见 docs/05 §7）。 */
public record NamingContext(String entity, long rowIndex, Map<String, String> params) {

    public NamingContext {
        params = params == null ? Map.of() : Map.copyOf(params);
    }
}
