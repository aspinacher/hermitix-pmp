package com.bb_docs.hermitix.mock.server.mq.context;

import com.bb_docs.hermitix.mock.server.contract.AbstractResponseContext;

/**
 * MQ 响应上下文：脚本写入应答消息体与头部（如 correlation-id）。
 * 处理器读取后组装 MESSAGE 帧回发（reply-to 目的地或订阅者）。
 */
public class MqResponseContext extends AbstractResponseContext {

    public MqResponseContext setStatusCode(int statusCode) {
        setStatusCodeValue(statusCode);
        return this;
    }
}
