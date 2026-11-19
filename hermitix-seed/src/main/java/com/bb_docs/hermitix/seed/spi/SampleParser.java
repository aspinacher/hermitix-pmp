package com.bb_docs.hermitix.seed.spi;

import com.bb_docs.hermitix.seed.spi.model.ParsedSample;

import java.nio.file.Path;

/** 样例解析器插件：把样例文件解析为字段画像（见 docs/03）。 */
public interface SampleParser {

    /** 能否处理该样例（按扩展名/内容判断）。 */
    boolean supports(Path sample);

    /** 解析并返回字段画像结果。 */
    ParsedSample parse(Path sample);
}
