package com.bb_docs.hermitix.mock.server.contract;

import com.bb_docs.hermitix.mock.server.tools.ScriptTools;

import java.util.List;
import java.util.Map;

/**
 * 统一请求上下文接口（协议无关）。
 * HTTP/TCP/其他协议均实现此接口，Groovy 脚本仅依赖此接口处理业务逻辑。
 */
public interface RequestContext {
    /**
     * 获取原始载荷字节数组。
     */
    byte[] getPayload();

    /**
     * 获取载荷文本（UTF-8 解码），二进制协议返回空字符串。
     */
    String getPayloadText();

    /**
     * 获取协议头部/元数据（如 HTTP 头、TCP 固定头字段等）。
     * Key 不区分大小写。
     */
    Map<String, List<String>> getHeaders();

    /**
     * 获取单个头部值（首个）。
     */
    default String getHeader(String name) {
        List<String> values = getHeaders().get(name);
        return values != null && !values.isEmpty() ? values.get(0) : null;
    }

    /**
     * 获取查询参数（HTTP query string / TCP 自定义参数）。
     */
    Map<String, List<String>> getQueryParams();

    /**
     * 获取路径参数（HTTP path variables / TCP 路由参数）。
     */
    Map<String, String> getPathParams();

    /**
     * 获取客户端 IP。
     */
    String getClientIp();

    /**
     * 获取请求时间戳（毫秒）。
     */
    long getTimestamp();

    /**
     * 获取协议类型标识（"http" / "tcp" / "custom"）。
     */
    String getProtocol();

    /**
     * 组级会话存储（同一交易组内跨请求共享；登录态/OTP 等多步场景）。
     *
     * <p>default 返回 null 兼容测试替身；**生产路径恒非空**——引擎在执行交易前注入
     * （{@code Transaction.invokeEntry}）。脚本用法见《用户手册/脚本API速查》。
     */
    default SessionStore getSession() {
        return null;
    }

    /**
     * 文件存取（M01）：以进程 {@code fileRoot} 为根的受限读写——对账/代发/报送等
     * 批量文件场景（典型组合：JOB 调度 + 脚本文件 API）。
     *
     * <p>default 返回 null 兼容测试替身；**生产路径恒非空**（与 session 同点注入）。
     * 文件空间进程内共享（跨组流转），路径逃逸拒做。
     */
    default FileStore getFiles() {
        return null;
    }

    /**
     * WebSocket 主动推送（M08 补完）：向**本交易组**建立的 WS 会话广播文本帧。
     * 典型组合：JOB 调度 + 脚本广播（cron 推行情）。default 返回 null 兼容测试替身；
     * 生产路径恒非空（与 session/files 同点注入）。
     */
    default WsBroadcast getWsBroadcast() {
        return null;
    }

    /**
     * SSE 主动推送（M14）：向**本交易组**建立的 SSE 长连接广播事件帧（{@code data: 文本}）。
     * 典型组合：JOB 调度 + 脚本广播 / 内部端点跨进程推（HTTP 长连接替代 WS，客户端零依赖）。
     * default 返回 null 兼容测试替身；生产路径恒非空（与 wsBroadcast 同点注入）。
     */
    default SseBroadcast getSseBroadcast() {
        return null;
    }

    /**
     * 脚本工具库（《平台公共/13-脚本工具库》）：编解码 / 摘要 / 加解密（含国密）/ 随机 /
     * 日期 / 金额 / 脱敏 / 字符串 / 报文格式转换 / 参数化 / 缓存 / 数据库 / Redis / 出站调用。
     *
     * <p>default 返回 null 兼容测试替身；**生产路径恒非空**（与 session/files 同点注入）。
     */
    default ScriptTools getTools() {
        return null;
    }

    // ===== 扩展属性（用于拦截器/脚本间传递数据） =====

    void setAttribute(String key, Object value);

    Object getAttribute(String key);

    default Object getAttribute(String key, Object defaultValue) {
        Object v = getAttribute(key);
        return v != null ? v : defaultValue;
    }

    boolean hasAttribute(String key);

    void removeAttribute(String key);
}