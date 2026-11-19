package com.bb_docs.hermitix.mock.server.proxy;

import com.bb_docs.hermitix.mock.server.contract.AbstractRequestContext;
import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine.Upstream;
import io.netty.handler.codec.http.QueryStringDecoder;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 代理挡板请求上下文：客户端发来的 HTTP 请求（method/uri/headers/query）。
 *
 * <p>头部按契约用 {@code Map<String, List<String>>}（键小写，与 Netty 头一致）。
 */
public class ProxyRequestContext extends AbstractRequestContext {

    private final String method;
    private final String uri;
    private final String path;
    private final Map<String, List<String>> queryParams;
    private final Map<String, List<String>> headers;

    public ProxyRequestContext(String method, String uri,
                               Map<String, List<String>> headers,
                               byte[] body,
                               Map<String, List<String>> queryParams,
                               String clientIp) {
        super(body, clientIp);
        this.method = method != null ? method.toUpperCase(Locale.ROOT) : "GET";
        this.uri = uri != null ? uri : "/";
        QueryStringDecoder decoder = new QueryStringDecoder(this.uri);
        this.path = decoder.path();
        this.queryParams = queryParams != null ? queryParams : decoder.parameters();
        this.headers = headers != null ? headers : Map.of();
    }

    public String getMethod() {
        return method;
    }

    /** 原始 uri（含 query）。 */
    public String getUri() {
        return uri;
    }

    /** 路径部分（不含 query）——路由匹配用这个。 */
    public String getPath() {
        return path;
    }

    // ===== 拦截式转发：脚本可改写的目标下游 =====

    /**
     * 拦截脚本指定的**目标下游**（null = 未指定，回落静态 upstream / 全局默认 / 纯观测）。
     *
     * <p>拦截脚本用 {@link #setUpstream} 改写它，实现「按 header/参数分流到不同下游」。
     * 用 record 不可变表达不了"脚本改写"，故这里持一个可变引用。
     */
    private Upstream targetUpstream;
    /** 拦截脚本是否**显式**设置过目标（含置 null = 短路）——未设置才回落静态 upstream。 */
    private boolean targetExplicit;
    /** 拦截脚本追加/改写的**出站请求头**（转发时叠加在客户端原始头之上）。 */
    private final Map<String, String> outgoingHeaders = new java.util.LinkedHashMap<>();

    /** 当前拦截指定的下游（null = 未指定）。 */
    public Upstream getTargetUpstream() {
        return targetUpstream;
    }

    /** 拦截脚本指定转发目标；传 null 表示不转发（短路，直接应答）。 */
    public void setUpstream(Upstream upstream) {
        this.targetUpstream = upstream;
        this.targetExplicit = true;   // 含置 null = 显式短路
    }

    /**
     * 设置**出站请求头**（转发给上游时生效；不改客户端原始头）。
     *
     * <p>拦截脚本用它给上游追加/改写头（如打路由标记）；传 null 值表示删该头。
     */
    public void setHeader(String name, String value) {
        if (name != null) {
            outgoingHeaders.put(name.toLowerCase(Locale.ROOT), value);
        }
    }

    /** 出站请求头快照（转发侧读）。 */
    public Map<String, String> getOutgoingHeaders() {
        return outgoingHeaders;
    }

    /** 拦截脚本是否**显式**指定过目标（null 值也算：表示显式短路）。 */
    public boolean isTargetExplicit() {
        return targetExplicit;
    }


    @Override
    public Map<String, List<String>> getHeaders() {
        return headers;
    }

    @Override
    public String getHeader(String name) {
        List<String> v = headers.get(name.toLowerCase(Locale.ROOT));
        return v != null && !v.isEmpty() ? v.get(0) : null;
    }

    @Override
    public String getProtocol() {
        return "http";
    }
}
