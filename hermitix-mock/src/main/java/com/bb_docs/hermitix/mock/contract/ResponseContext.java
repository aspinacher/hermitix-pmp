package com.bb_docs.hermitix.mock.server.contract;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * 统一响应上下文接口（协议无关）。
 * Groovy 脚本通过此接口构建响应，协议适配层负责编码发送。
 */
public interface ResponseContext {
    /**
     * 设置响应载荷（字节数组）。
     */
    ResponseContext setPayload(byte[] payload);

    /**
     * 设置响应载荷（文本，UTF-8 编码）。
     */
    default ResponseContext setPayloadText(String text) {
        return setPayload(text != null ? text.getBytes(StandardCharsets.UTF_8) : new byte[0]);
    }

    /**
     * 设置响应头部。
     */
    ResponseContext setHeader(String name, String value);

    /**
     * 批量设置响应头。
     */
    default ResponseContext setHeaders(Map<String, String> headers) {
        if (headers != null) {
            headers.forEach(this::setHeader);
        }
        return this;
    }

    /**
     * 获取完整响应字节（协议适配层调用）。
     */
    byte[] getResponseBytes();

    /**
     * 获取响应头部（协议适配层调用）。
     */
    Map<String, String> getHeaders();

    /**
     * 获取响应状态码（HTTP 专用，其他协议可返回 0）。
     */
    int getStatusCode();

    /**
     * 获取响应体文本（便于测试/调试）。
     */
    String getBody();
}
