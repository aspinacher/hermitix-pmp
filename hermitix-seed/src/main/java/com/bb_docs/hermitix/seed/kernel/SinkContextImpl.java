package com.bb_docs.hermitix.seed.kernel;

import com.bb_docs.hermitix.seed.spi.SinkContext;

import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.Map;

/** {@link SinkContext} 的默认实现；{@code base} 即工作区（随 Task.dictBase 过网）。 */
public record SinkContextImpl(Path target, Charset encoding, Map<String, Object> options,
                              Path base)
        implements SinkContext {

    public SinkContextImpl {
        options = options == null ? Map.of() : Map.copyOf(options);
    }

    /** 兼容构造：base=null（无工作区；需要 base 的输出端会对 null 显式报错）。 */
    public SinkContextImpl(Path target, Charset encoding, Map<String, Object> options) {
        this(target, encoding, options, null);
    }
}
