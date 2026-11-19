package com.bb_docs.hermitix.mock.server.base;

import java.util.HashMap;
import java.util.Map;

/**
 * 路由匹配结果：命中的交易 + 提取的路径参数。
 *
 * <p>record（JDK 21 重构）：不可变值对象，equals/hashCode 随组件生成；
 * pathParams 的归一（null → 空表）放紧凑构造器——语义与旧类逐字节一致。
 */
public record MatchResult(Transaction transaction, Map<String, String> pathParams) {

    public MatchResult {
        pathParams = pathParams != null ? pathParams : new HashMap<>();
    }
}
