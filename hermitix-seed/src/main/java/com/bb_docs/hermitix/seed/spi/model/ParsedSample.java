package com.bb_docs.hermitix.seed.spi.model;

import java.nio.charset.Charset;
import java.util.List;

/** 样例反推结果：编码 + 字段画像列表（见 docs/03 §4/§5）。 */
public record ParsedSample(Charset encoding, List<FieldProfile> fields) {

    public ParsedSample {
        fields = List.copyOf(fields);
    }
}
