package com.bb_docs.hermitix.mock.server.contract;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 请求上下文抽象基类：收拢各协议上下文重复的「载荷 / 客户端标识 / 时间戳 / 扩展属性」样板。
 *
 * <p>协议子类只需提供协议特有的头部、路由参数与 {@link #getProtocol()}；
 * 无查询/路径参数语义的协议沿用基类默认的空映射。
 */
public abstract class AbstractRequestContext implements RequestContext {

    private final byte[] payload;
    private final String clientIp;
    private final long timestamp;
    private final Map<String, Object> attributes = new ConcurrentHashMap<>();
    /** 组级会话存储（引擎执行前注入，见 {@link #setSession}）；null = 未注入（测试替身）。 */
    private volatile SessionStore session;
    /** 文件存取（M01，进程级共享实例；引擎执行前注入）；null = 未注入（测试替身）。 */
    private volatile FileStore files;
    /** WS 主动推送（M08，组级注册表；引擎执行前注入）；null = 未注入（测试替身）。 */
    private volatile WsBroadcast wsBroadcast;
    /** SSE 主动推送（M14，组级注册表；引擎执行前注入）；null = 未注入（测试替身）。 */
    private volatile SseBroadcast sseBroadcast;
    /** 脚本工具库（《13》，组级实例；引擎执行前注入）；null = 未注入（测试替身）。 */
    private volatile com.bb_docs.hermitix.mock.server.tools.ScriptTools tools;

    protected AbstractRequestContext(byte[] payload, String clientIp, long timestamp) {
        this.payload = payload != null ? payload : new byte[0];
        this.clientIp = clientIp != null ? clientIp : "unknown";
        this.timestamp = timestamp;
    }

    /** 便捷构造：时间戳取当前时刻。 */
    protected AbstractRequestContext(byte[] payload, String clientIp) {
        this(payload, clientIp, System.currentTimeMillis());
    }

    @Override
    public byte[] getPayload() {
        return payload;
    }

    @Override
    public String getPayloadText() {
        return new String(payload, StandardCharsets.UTF_8);
    }

    @Override
    public String getClientIp() {
        return clientIp;
    }

    @Override
    public long getTimestamp() {
        return timestamp;
    }

    /** 默认无查询参数；HTTP/TCP 等有语义的协议覆盖。 */
    @Override
    public Map<String, List<String>> getQueryParams() {
        return Collections.emptyMap();
    }

    /** 默认无路径参数；HTTP/TCP 等有语义的协议覆盖。 */
    @Override
    public Map<String, String> getPathParams() {
        return Collections.emptyMap();
    }

    @Override
    public SessionStore getSession() {
        return session;
    }

    /** 引擎在执行交易前注入组级会话（{@code Transaction.invokeEntry}）；可重复调用（幂等）。 */
    public void setSession(SessionStore session) {
        this.session = session;
    }

    @Override
    public FileStore getFiles() {
        return files;
    }

    /** 引擎在执行交易前注入文件存取（进程级共享实例）；可重复调用（幂等）。 */
    public void setFiles(FileStore files) {
        this.files = files;
    }

    @Override
    public WsBroadcast getWsBroadcast() {
        return wsBroadcast;
    }

    /** 引擎在执行交易前注入 WS 广播（组级注册表）；可重复调用（幂等）。 */
    public void setWsBroadcast(WsBroadcast wsBroadcast) {
        this.wsBroadcast = wsBroadcast;
    }

    @Override
    public SseBroadcast getSseBroadcast() {
        return sseBroadcast;
    }

    /** 引擎在执行交易前注入 SSE 广播（组级注册表）；可重复调用（幂等）。 */
    public void setSseBroadcast(SseBroadcast sseBroadcast) {
        this.sseBroadcast = sseBroadcast;
    }

    @Override
    public com.bb_docs.hermitix.mock.server.tools.ScriptTools getTools() {
        return tools;
    }

    /** 引擎在执行交易前注入脚本工具库（组级实例）；可重复调用（幂等）。 */
    public void setTools(com.bb_docs.hermitix.mock.server.tools.ScriptTools tools) {
        this.tools = tools;
    }

    @Override
    public void setAttribute(String key, Object value) {
        attributes.put(key, value);
    }

    @Override
    public Object getAttribute(String key) {
        return attributes.get(key);
    }

    @Override
    public boolean hasAttribute(String key) {
        return attributes.containsKey(key);
    }

    @Override
    public void removeAttribute(String key) {
        attributes.remove(key);
    }
}
