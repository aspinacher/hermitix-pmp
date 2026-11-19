package com.bb_docs.hermitix.mock.server.http;

import com.bb_docs.hermitix.mock.server.contract.AbstractRequestContext;
import io.netty.handler.codec.http.HttpHeaders;
import io.netty.handler.codec.http.HttpMethod;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * HTTP 请求上下文，封装 Netty 请求信息供 Groovy 脚本使用。
 */
public class HttpRequestContext extends AbstractRequestContext {
    private final String uri;
    private final HttpMethod method;
    private final Map<String, List<String>> headers;
    private final Map<String, List<String>> queryParams;
    private final Map<String, String> pathParams;

    public HttpRequestContext(String uri, HttpMethod method, Map<String, List<String>> headers,
                               Map<String, List<String>> queryParams, byte[] payload,
                               Map<String, String> pathParams, String clientIp) {
        super(payload, clientIp);
        this.uri = uri;
        this.method = method;
        this.headers = caseInsensitive(headers);
        this.queryParams = queryParams != null ? queryParams : Collections.emptyMap();
        this.pathParams = pathParams != null ? pathParams : Collections.emptyMap();
    }

    /** 由 Netty 头**一次遍历**构造（事件线程热路径）：省去「先建中间 Map 再复制进 TreeMap」的二次开销。 */
    public static HttpRequestContext fromNettyHeaders(String uri, HttpMethod method, HttpHeaders nettyHeaders,
                                                      Map<String, List<String>> queryParams, byte[] payload,
                                                      Map<String, String> pathParams, String clientIp) {
        Map<String, List<String>> ci = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (nettyHeaders != null) {
            for (Map.Entry<String, String> h : nettyHeaders) {
                ci.computeIfAbsent(h.getKey(), k -> new ArrayList<>()).add(h.getValue());
            }
        }
        return new HttpRequestContext(uri, method, ci, queryParams, payload, pathParams, clientIp);
    }

    /**
     * 归一为**大小写不敏感**的多值映射（契约见 RequestContext.getHeaders()）——避免客户端发
     * "Content-Type" 而脚本读 getHeader("content-type") 落空；同键不同大小写按 HTTP 语义合并。
     * 若传入的已是大小写不敏感 TreeMap（如 {@link #fromNettyHeaders} 建好的），直接复用、免二次复制。
     */
    @SuppressWarnings("unchecked")
    private static Map<String, List<String>> caseInsensitive(Map<String, List<String>> headers) {
        if (headers instanceof TreeMap<?, ?> tm && tm.comparator() == String.CASE_INSENSITIVE_ORDER) {
            return headers;
        }
        Map<String, List<String>> ci = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        if (headers != null) {
            headers.forEach((k, v) -> ci.merge(k, v, (a, b) -> {
                List<String> merged = new ArrayList<>(a);
                merged.addAll(b);
                return merged;
            }));
        }
        return ci;
    }

    public String getUri() { return uri; }
    public HttpMethod getMethod() { return method; }
    public String getMethodName() { return method.name(); }
    @Override public Map<String, List<String>> getHeaders() { return headers; }
    public List<String> getHeaderValues(String name) { return headers.get(name); }
    @Override public Map<String, List<String>> getQueryParams() { return queryParams; }
    public String getQueryParam(String name) {
        List<String> values = queryParams.get(name);
        return values != null && !values.isEmpty() ? values.get(0) : null;
    }
    public List<String> getQueryParamValues(String name) { return queryParams.get(name); }
    public String getBody() { return getPayloadText(); }
    @Override public Map<String, String> getPathParams() { return pathParams; }
    public String getPathParam(String name) { return pathParams.get(name); }

    @Override
    public String getProtocol() {
        return "http";
    }
}
