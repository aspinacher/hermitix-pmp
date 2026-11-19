package com.bb_docs.hermitix.orbit.web;

import java.nio.ByteBuffer;
import java.util.function.Consumer;

/**
 * 引擎无关的 HTTP 响应写出接口：Jetty 与 Netty 双引擎共用的「写回面」。
 *
 * <p><b>为什么要有它</b>：{@link RequestHandler} 的业务管线（认证 → 路由 → 权限 → 处理器 → 统一信封）
 * 与容器无关，但写回动作（状态码 / 响应头 / 正文）原本直接落在 Jetty 的 {@code Response} 上。
 * 抽出本接口后，同一套管线既能跑在 Jetty（回滚位）也能跑在 Netty（默认引擎）——
 * 引擎差异全部关进各自的适配实现里（CLAUDE.md 第 7 条：可切换的，把决定权留给运行时）。</p>
 *
 * <p><b>两种写出形态</b>：
 * <ul>
 *   <li><b>一次性</b>（接口信封 / 静态资源 / RAW）：{@code setStatus} + {@code putHeader} 之后
 *       一次 {@code write(true, …)}——引擎实现据此组装完整响应（含 Content-Length）。</li>
 *   <li><b>流式</b>（SSE 长连接）：多次 {@code write(false, …)} 逐帧写出，结束时 {@link #finish()}
 *       ——Netty 侧以「连接关闭」终结流（SSE 客户端只读流、不依赖消息边界，语义等价 Jetty 的分块）。</li>
 * </ul>
 *
 * <p><b>提交时机</b>：状态码与响应头在**首次 write 之前**设置均有效；引擎实现各自保证
 * 首帧写出时带上全部头（Netty 侧惰性组装首包，Jetty 侧本就 write 时提交）。</p>
 *
 * @author aspinacher
 * @since 2026-11-18
 */
public interface HttpResponseSink {

    /** 设置响应状态码（首次 write 前有效）。 */
    void setStatus(int status);

    /** 追加一个响应头（首次 write 前有效；同名多次调用按多值处理由实现决定）。 */
    void putHeader(String name, String value);

    /**
     * 写一段响应正文。
     *
     * @param last       是否最后一段（true = 写完即完结响应，含 Content-Length 场景）
     * @param buffer     正文内容（实现持有后即不再引用，调用方用后可复用）
     * @param onSuccess  写出成功回调（可为 null；SSE 泵用它接着写下一帧）
     * @param onFailure  写出失败回调（可为 null；SSE 用它触发连接关闭清理）
     */
    void write(boolean last, ByteBuffer buffer, Runnable onSuccess, Consumer<Throwable> onFailure);

    /** 完结一个**流式**响应（SSE 关闭时）：跑引擎侧的收尾（Jetty 完结回调 / Netty 关连接）。 */
    void finish();

    /** 异常完结（SSE 写失败等）：引擎侧按失败收尾。 */
    void fail(Throwable error);
}
