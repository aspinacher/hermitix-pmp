package com.bb_docs.hermitix.load.httpdriver;

import com.bb_docs.hermitix.load.api.ErrKind;
import com.bb_docs.hermitix.load.api.HttpRequest;
import com.bb_docs.hermitix.load.api.Result;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;

/**
 * HTTP 驱动：执行一次 HTTP 请求。
 *
 * <p>与 Go 版 {@code internal/httpdriver} 对应。同样的三条语义：
 *
 * <ol>
 *   <li><b>每条返回路径都要填 Duration</b>——包括"请求类型不对"那条。
 *       上层按样本数判断"有没有数据"，不填会让该字段在类型错的路径上恒 0，
 *       看起来像"驱动测不出耗时"，比真实的 0 更难排查。</li>
 *   <li><b>类型不匹配归脚本错误</b>（不是协议错误）：脚本侧没有编译期检查，
 *       这是唯一能让调用方感知"传错了"的方式。</li>
 *   <li>4xx/5xx 归协议错误、连接失败归传输错误（见 {@link #do}）。</li>
 * </ol>
 *
 * <p><b>连接复用</b>：{@link HttpClient} 自带连接池，
 * 但它按 host 复用而不按虚拟用户隔离——而 hermitix-load 要求
 * "每个虚拟用户一份会话"（Cookie 不能串）。
 * 这里的做法是<b>每个虚拟用户一个 HttpClient</b>：隔离靠隔离解决，
 * 而不是靠不共享连接池。
 */
public final class Session {

    /** 每个虚拟用户一份 client——连接与 Cookie 都不跨用户共享。 */
    private final HttpClient client;

    /** 虚拟用户编号。 */
    private final int userId;

    /** 单次请求的默认超时。 */
    private final Duration timeout;

    public Session(int userId, Duration connectTimeout, Duration requestTimeout) {
        this.userId = userId;
        this.timeout = requestTimeout;
        this.client = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                // 不自动跟随重定向：跟随与否由脚本决定（Go 侧同样把
                // followRedirect 作为请求字段传下来）。
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    /** 虚拟用户编号。 */
    public int userId() {
        return userId;
    }

    /**
     * 执行一次 HTTP 请求。
     *
     * <p><b>方法名不叫 do</b>：`do` 是 Java 的关键字（老式 do-while 语句，
     * Java 5 起废弃但仍是保留字），不能作方法名。Go 侧对应的
     * {@code proto.Session.Do} 在这里对应 {@link #execute}。
     *
     * @param step 步骤名（进报表）
     * @param req  必须是 {@link HttpRequest}；别的类型归脚本错误
     */
    public Result execute(String step, Object req) {
        // 从入口计时：契约要求每条返回路径都填 Duration。
        long startNanos = System.nanoTime();

        if (!(req instanceof HttpRequest)) {
            return new Result(step, 0, "", null,
                    new IllegalArgumentException(
                            "HTTP 驱动需要 com.bb_docs.hermitix.load.api.HttpRequest，实得 "
                                    + (req == null ? "null" : req.getClass().getName())),
                    ErrKind.SCRIPT_ERROR,
                    Duration.ofNanos(System.nanoTime() - startNanos));
        }
        HttpRequest r = (HttpRequest) req;

        URI uri;
        try {
            uri = URI.create(r.url);
        } catch (IllegalArgumentException e) {
            // URL 拼错归脚本错误：这是脚本写错了，不是网络问题。
            return new Result(step, 0, "", null,
                    new IllegalArgumentException("URL 非法: " + r.url, e),
                    ErrKind.SCRIPT_ERROR,
                    Duration.ofNanos(System.nanoTime() - startNanos));
        }

        Duration t = r.timeoutMs > 0 ? Duration.ofMillis(r.timeoutMs) : timeout;

        // JDK 的 HttpRequest 与 com.bb_docs.hermitix.load.api.HttpRequest 同名，
        // 这里必须用全限定名区分——import 进来会互相覆盖。
        java.net.http.HttpRequest.Builder b =
                java.net.http.HttpRequest.newBuilder(uri).timeout(t);
        // 方法：空则按 GET（Go 侧同样是空方法回落 GET）。
        String method = r.method == null || r.method.isBlank() ? "GET" : r.method;
        b.method(method, java.net.http.HttpRequest.BodyPublishers.ofString(
                r.body == null ? "" : r.body));
        for (var e : r.headers.entrySet()) {
            b.header(e.getKey(), e.getValue());
        }

        try {
            java.net.http.HttpResponse<String> resp = client.send(
                    b.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
            return toResult(step, resp, startNanos);
        } catch (java.net.http.HttpTimeoutException e) {
            // 超时归传输错误：连接失败/超时/DNS 都是同一类。
            return transportError(step, e, startNanos);
        } catch (java.io.IOException e) {
            return transportError(step, e, startNanos);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return transportError(step, e, startNanos);
        }
    }

    /** 4xx/5xx 归协议错误：请求成功送达，是业务层拒绝了。 */
    private Result toResult(String step, java.net.http.HttpResponse<String> resp, long startNanos) {
        Duration dur = Duration.ofNanos(System.nanoTime() - startNanos);
        int status = resp.statusCode();

        java.util.Map<String, String> headers = new java.util.LinkedHashMap<>();
        resp.headers().map().forEach((k, v) -> headers.put(k, v.isEmpty() ? "" : v.get(0)));

        if (status >= 400) {
            return new Result(step, status, resp.body(), headers,
                    new IllegalStateException("HTTP " + status),
                    ErrKind.PROTOCOL_ERROR, dur);
        }
        return new Result(step, status, resp.body(), headers, null, ErrKind.OK, dur);
    }

    private Result transportError(String step, Exception e, long startNanos) {
        return new Result(step, 0, "", null, e, ErrKind.TRANSPORT_ERROR,
                Duration.ofNanos(System.nanoTime() - startNanos));
    }

    /** 关闭会话。JDK 的 HttpClient 没有显式关闭方法，连接池由 GC 回收。 */
    public void close() {
    }
}
