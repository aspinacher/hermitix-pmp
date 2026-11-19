package com.bb_docs.hermitix.mock.server.tcp.context;

import com.bb_docs.hermitix.mock.server.contract.AbstractResponseContext;

/**
 * TCP 响应上下文实现。
 * Groovy 脚本构建响应，编码器负责序列化发送。
 */
public class TcpResponseContext extends AbstractResponseContext {

    public TcpResponseContext setStatusCode(int statusCode) {
        setStatusCodeValue(statusCode);
        return this;
    }
}
