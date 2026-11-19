package com.bb_docs.hermitix.mock.server.tcp.context;

import com.bb_docs.hermitix.mock.server.contract.AbstractRequestContext;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * TCP 请求上下文实现。
 * 封装解码后的 TCP 包信息，供 Groovy 脚本使用。
 */
public class TcpRequestContext extends AbstractRequestContext {

    private final Map<String, List<String>> headers;
    private final Map<String, List<String>> queryParams;
    private final Map<String, String> pathParams;

    public TcpRequestContext(byte[] payload, Map<String, List<String>> headers,
                             Map<String, List<String>> queryParams,
                             Map<String, String> pathParams, String clientIp) {
        super(payload, clientIp);
        this.headers = headers != null ? headers : Collections.emptyMap();
        this.queryParams = queryParams != null ? queryParams : Collections.emptyMap();
        this.pathParams = pathParams != null ? pathParams : Collections.emptyMap();
    }

    @Override
    public Map<String, List<String>> getHeaders() {
        return headers;
    }

    @Override
    public Map<String, List<String>> getQueryParams() {
        return queryParams;
    }

    @Override
    public Map<String, String> getPathParams() {
        return pathParams;
    }

    @Override
    public String getProtocol() {
        return "tcp";
    }
}
