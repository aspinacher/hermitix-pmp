package com.bb_docs.hermitix.mock.server.base;

import java.util.Map;

/**
 * 组端点：交易组对外服务的端点信息（每组一个端口 + 组级编解码器配置）。
 *
 * <p>record（JDK 21 重构）：不可变值对象，equals/hashCode 随组件生成；
 * 归一逻辑（codecType/codecConfig 缺省）放紧凑构造器——语义与旧类逐字节一致。
 */
public record GroupEndpoint(String groupName, int port, String codecType, Map<String, Object> codecConfig) {

    public GroupEndpoint {
        codecType = codecType != null ? codecType : "fixed-header";
        codecConfig = codecConfig != null ? codecConfig : Map.of();
    }

    @Override
    public String toString() {
        return groupName + ":" + port + "(" + codecType + ")";
    }
}
