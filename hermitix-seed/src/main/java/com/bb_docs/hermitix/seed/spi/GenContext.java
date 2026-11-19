package com.bb_docs.hermitix.seed.spi;

import com.bb_docs.hermitix.seed.spi.model.Value;

import java.util.List;
import java.util.Map;

/**
 * 字段生成上下文。生成函数必须是纯函数：仅由 (行号, 已算字段, 参数, 种子) 决定输出，
 * 不依赖任何外部可变状态（见 docs/11 §2/§4）。
 */
public interface GenContext {

    /** 本行在实体内的行号（从 0 起）。 */
    long rowIndex();

    /** 本行在整次运行内的全局行号（跨实体累计）。 */
    long globalIndex();

    /** 取同行已求值的字段；字段不存在时抛 {@link IllegalArgumentException}。 */
    Value field(String name);

    /** 取外部参数；不存在时抛 {@link IllegalArgumentException}。 */
    String param(String name);

    /** 本字段专属的确定性随机流。 */
    Rng rng();

    /** 引用其它实体某行的字段值（行号关联，见 docs/02）。 */
    Value ref(String entity, String field, long rowIndex);

    /** 取字典的候选值快照（见 docs/09 §2）。 */
    List<String> dict(String name);

    /** 当前字段声明的参数（脚本 field 的 params），供生成器读取自身配置。 */
    Map<String, Object> options();

    /** 取当前字段某参数；缺省返回 {@code defaultValue}。 */
    default Object option(String key, Object defaultValue) {
        Object v = options().get(key);
        return v == null ? defaultValue : v;
    }
}
