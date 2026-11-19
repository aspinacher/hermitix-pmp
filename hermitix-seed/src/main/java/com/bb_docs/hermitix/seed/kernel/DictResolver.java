package com.bb_docs.hermitix.seed.kernel;

import java.util.List;

/** 取字典值集合（由引擎实现，供 {@link GenContextImpl#dict} 使用）。 */
@FunctionalInterface
interface DictResolver {

    /** 不存在时返回 {@code null}。 */
    List<String> resolve(String name);
}
