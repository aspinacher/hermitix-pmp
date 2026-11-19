package com.bb_docs.hermitix.seed.kernel;

import com.bb_docs.hermitix.seed.spi.model.Value;

/** 解析其它实体某行某字段的值（由引擎实现，供 {@link GenContextImpl#ref} 使用）。 */
@FunctionalInterface
interface RefResolver {

    /**
     * @param depth 当前引用嵌套深度，用于阻断循环引用
     */
    Value resolve(String entity, String field, long rowIndex, int depth);
}
