package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.contract.RequestContext;
import com.bb_docs.hermitix.mock.server.contract.ResponseContext;

import java.util.List;
import java.util.Map;

/**
 * Lua 交易脚本的**全局函数 API**（M13）。
 *
 * <p>形态选择记录（踩坑换来的，别改回对象桥）：luaj 的 {@code CoerceJavaToLua} 对象
 * 方法查找在本仓有三处墙——嵌套类方法查不到（attempt to call nil）、协议响应类的
 * 协变返回/接口默认同名方法抛 "object is not an instance of declaring class"、
 * Lua table→Java Map 参数 coercion 报 bad argument。**全局函数 + ThreadLocal 上下文**
 * 全部绕开（static 方法 + String/基本类型入参，luaj 的 static method 调用简单可靠）。
 *
 * <p>Lua 侧用法（无需 receiver）：
 * <pre>{@code
 * function execute()
 *   local acct = hquery("acct")        -- 查询参数/自定义参数（取首值）
 *   local body = hbody()               -- 请求体文本
 *   htext("OK:" .. acct)               -- 文本响应
 *   hjson('{"code":0}')                -- JSON 响应（Lua 字符串，可拼或 json.encode）
 *   hstatus(201)
 *   hout("X-Trace", "abc")             -- 响应头
 * end
 * }</pre>
 *
 * <p>上下文经 {@link ThreadLocal} 绑定/清理（finally clear——业务池线程复用，
 * 泄漏会让下个请求读到别人的 request）。
 */
public final class LuaApi {

    private static final ThreadLocal<RequestContext> REQ = new ThreadLocal<>();
    private static final ThreadLocal<ResponseContext> RESP = new ThreadLocal<>();

    /** 公开无参构造（luaj 实例方法路径——static 方法调用 luaj 会把 receiver 塞进首参）。 */
    public LuaApi() {
    }

    /** 绑定当前线程的请求上下文（invoke 前调；static——上下文全局按线程）。 */
    public static void bind(RequestContext request, ResponseContext response) {
        REQ.set(request);
        RESP.set(response);
    }

    /** 当前线程绑定的请求上下文（供 {@link LuaTools} 取用）；未绑定返回 null。 */
    public static RequestContext currentRequest() {
        return REQ.get();
    }

    /** 清理（invoke 后 finally 调——线程池复用防串号）。 */
    public static void clear() {
        REQ.remove();
        RESP.remove();
    }

    public String hquery(String name) {
        RequestContext rc = REQ.get();
        if (rc == null) {
            return null;
        }
        Map<String, List<String>> q = rc.getQueryParams();
        List<String> v = q.get(name);
        return v != null && !v.isEmpty() ? v.get(0) : null;
    }

    public String hheader(String name) {
        RequestContext rc = REQ.get();
        if (rc == null) {
            return null;
        }
        List<String> v = rc.getHeaders().get(name);
        return v != null && !v.isEmpty() ? v.get(0) : null;
    }

    public String hbody() {
        RequestContext rc = REQ.get();
        return rc == null ? null : new String(rc.getPayload(), java.nio.charset.StandardCharsets.UTF_8);
    }

    public String hpath(String name) {
        RequestContext rc = REQ.get();
        return rc == null ? null : rc.getPathParams().get(name);
    }

    public void htext(String t) {
        ResponseContext r = RESP.get();
        if (r != null) {
            r.setPayloadText(t == null ? "" : t);
        }
    }

    /** JSON 响应（入参是 **JSON 文本**——Lua 侧拼字符串或 json.encode(table)）。 */
    public void hjson(String jsonText) {
        ResponseContext r = RESP.get();
        if (r != null) {
            r.setPayload((jsonText == null ? "{}" : jsonText).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    /** HTTP 语义：设置状态码；非 HTTP 协议静默。 */
    public void hstatus(int code) {
        ResponseContext r = RESP.get();
        if (r == null) {
            return;
        }
        try {
            r.getClass().getMethod("status", int.class).invoke(r, code);
        } catch (ReflectiveOperationException ignored) {
        }
    }

    public void hout(String k, String v) {
        ResponseContext r = RESP.get();
        if (r != null) {
            r.setHeader(k, v);
        }
    }
}