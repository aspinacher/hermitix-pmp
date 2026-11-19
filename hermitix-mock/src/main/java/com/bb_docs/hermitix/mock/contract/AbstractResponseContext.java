package com.bb_docs.hermitix.mock.server.contract;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * 响应上下文抽象基类：收拢各协议响应上下文重复的「载荷 / 响应头 / 状态码」样板。
 *
 * <p>协议子类只需补协议特有的便捷方法（如 HTTP 的 json/text/html/status）；
 * 响应头映射由构造传入（HTTP 用大小写不敏感映射，其余用普通 HashMap）。
 */
public abstract class AbstractResponseContext implements ResponseContext {

    private byte[] payload = new byte[0];
    private final Map<String, String> headers;
    private int statusCode = 200;

    protected AbstractResponseContext() {
        this(new HashMap<>());
    }

    protected AbstractResponseContext(Map<String, String> headers) {
        this.headers = headers;
    }

    @Override
    public ResponseContext setPayload(byte[] payload) {
        setPayloadBytes(payload);
        return this;
    }

    /** 写原始响应字节（子类复用；null 归一为空）。 */
    protected final void setPayloadBytes(byte[] payload) {
        this.payload = payload != null ? payload : new byte[0];
    }

    @Override
    public ResponseContext setHeader(String name, String value) {
        // name 为 null 时忽略（大小写不敏感映射遇 null 键会 NPE）
        if (name != null) {
            headers.put(name, value);
        }
        return this;
    }

    @Override
    public byte[] getResponseBytes() {
        return payload;
    }

    @Override
    public Map<String, String> getHeaders() {
        return headers;
    }

    @Override
    public int getStatusCode() {
        return statusCode;
    }

    @Override
    public String getBody() {
        return new String(payload, StandardCharsets.UTF_8);
    }

    /** 设置状态码（HTTP 之外的协议用它；HTTP 另存枚举状态并覆盖 {@link #getStatusCode()}）。 */
    protected final void setStatusCodeValue(int code) {
        this.statusCode = code;
    }
}
