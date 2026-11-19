package com.bb_docs.hermitix.seed.spi.model;

import java.util.List;

/**
 * 参数描述：插件用它「自描述」可配置项，GUI/Web 据此自动生成参数表单
 * （见 docs/17 §5、docs/23 §6）。
 */
public record ParamSpec(
        String key,
        String label,
        Kind kind,
        Object defaultValue,
        List<String> options) {

    /** 参数控件类型。 */
    public enum Kind {
        TEXT, INT, DECIMAL, BOOLEAN, ENUM, RANGE
    }

    public ParamSpec {
        options = options == null ? null : List.copyOf(options);
    }

    public static ParamSpec text(String key, String label, String def) {
        return new ParamSpec(key, label, Kind.TEXT, def, null);
    }

    public static ParamSpec bool(String key, String label, boolean def) {
        return new ParamSpec(key, label, Kind.BOOLEAN, def, null);
    }

    public static ParamSpec integer(String key, String label, long def) {
        return new ParamSpec(key, label, Kind.INT, def, null);
    }

    public static ParamSpec enumOf(String key, String label, List<String> options, String def) {
        return new ParamSpec(key, label, Kind.ENUM, def, options);
    }
}
