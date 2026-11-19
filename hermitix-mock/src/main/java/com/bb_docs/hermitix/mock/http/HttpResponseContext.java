package com.bb_docs.hermitix.mock.server.http;

import com.bb_docs.hermitix.mock.server.base.Json;
import com.bb_docs.hermitix.mock.server.contract.AbstractResponseContext;
import io.netty.handler.codec.http.HttpResponseStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

/**
 * HTTP 响应上下文，供 Groovy 脚本构建响应。
 *
 * 提供链式 setter：status / header / body；以及便捷内容类型方法 json / text / html / xml。
 * 默认返回 JSON（application/json; charset=utf-8）。
 *
 * <p><b>体以字节存</b>：{@link #setPayload(byte[])} 原样保留（GBK 报文/二进制体不会被 UTF-8 往返破坏），
 * 文本方法按 UTF-8 编码。
 */
public class HttpResponseContext extends AbstractResponseContext {
    private static final Logger log = LoggerFactory.getLogger(HttpResponseContext.class);

    private HttpResponseStatus status = HttpResponseStatus.OK;

    public HttpResponseContext() {
        super(defaultHeaders());
    }

    /** 大小写不敏感头映射 + 两个默认头（脚本可覆盖）。 */
    private static Map<String, String> defaultHeaders() {
        Map<String, String> h = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        h.put("Content-Type", "application/json; charset=utf-8");
        h.put("Server", "Hermitix-HTTP-Server");
        return h;
    }

    /** 设置 HTTP 状态码（Netty 枚举）。 */
    public HttpResponseContext status(HttpResponseStatus status) {
        this.status = status;
        return this;
    }

    /** 设置 HTTP 状态码（整型）。 */
    public HttpResponseContext status(int code) {
        this.status = HttpResponseStatus.valueOf(code);
        return this;
    }

    @Override
    public HttpResponseContext setHeader(String name, String value) {
        super.setHeader(name, value);
        return this;
    }

    /** 批量设置响应头。 */
    @Override
    public HttpResponseContext setHeaders(Map<String, String> headers) {
        if (headers != null) {
            headers.forEach(this::setHeader);
        }
        return this;
    }

    /** 直接设置响应体**原始字节**（不改变 Content-Type）；二进制/非 UTF-8 报文原样保留。 */
    @Override
    public HttpResponseContext setPayload(byte[] payload) {
        setPayloadBytes(payload);
        return this;
    }

    /** 以文本设置响应体（UTF-8）。 */
    @Override
    public HttpResponseContext setPayloadText(String text) {
        setPayloadBytes(text != null ? text.getBytes(StandardCharsets.UTF_8) : new byte[0]);
        return this;
    }

    /** 设置响应体（字符串，兼容旧代码）。 */
    public HttpResponseContext body(String body) {
        return setPayloadText(body);
    }

    /** 序列化为 JSON 并设置为响应体。 */
    public HttpResponseContext json(Object obj) {
        try {
            return respond("application/json; charset=utf-8", Json.MAPPER.writeValueAsString(obj));
        } catch (Exception e) {
            // 不静默：序列化失败会让客户端收到空 JSON，必须留日志（此前吞成 "{}" 无任何痕迹）
            log.warn("响应 JSON 序列化失败，回空对象 {}: {}", obj == null ? "null" : obj.getClass().getName(),
                e.toString());
            return respond("application/json; charset=utf-8", "{}");
        }
    }

    /** 以纯文本作为响应体。 */
    public HttpResponseContext text(String text) {
        return respond("text/plain; charset=utf-8", text);
    }

    /** 以 HTML 作为响应体。 */
    public HttpResponseContext html(String html) {
        return respond("text/html; charset=utf-8", html);
    }

    /** 以 XML 作为响应体。 */
    public HttpResponseContext xml(String xml) {
        return respond("application/xml; charset=utf-8", xml);
    }

    /** 统一写入 Content-Type 与响应体（UTF-8 文本）。 */
    private HttpResponseContext respond(String contentType, String bodyText) {
        getHeaders().put("Content-Type", contentType);
        setPayloadBytes(bodyText != null ? bodyText.getBytes(StandardCharsets.UTF_8) : new byte[0]);
        return this;
    }

    /** 获取响应状态码（Netty 枚举）。 */
    public HttpResponseStatus getStatus() { return status; }

    /** 获取响应状态码（整型）。 */
    @Override
    public int getStatusCode() {
        return status.code();
    }
}
