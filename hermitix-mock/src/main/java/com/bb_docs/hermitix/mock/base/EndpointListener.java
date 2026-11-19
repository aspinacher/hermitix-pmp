package com.bb_docs.hermitix.mock.server.base;

import java.util.Map;

/**
 * 端点变更监听器：扫描发现组的端口/编解码器配置变更时回调（全量快照）。
 */
public interface EndpointListener {
    /** 当前所有组端点配置变更时调用。
     * @param endpoints Map<groupName, GroupEndpoint>
     */
    void onEndpointsChanged(Map<String, GroupEndpoint> endpoints);
}