package com.bb_docs.hermitix.orbit.server;

import com.bb_docs.hermitix.orbit.web.HttpResponseSink;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelFutureListener;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.DefaultHttpResponse;
import io.netty.handler.codec.http.DefaultHttpContent;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Netty 的 {@link HttpResponseSink} 实现：把「状态码 + 头 + 正文」惰性组装成 Netty 消息。
 *
 * <p><b>两种写出形态</b>（与接口约定一致）：
 * <ul>
 *   <li><b>一次性</b>（{@code write(last=true)}）：组装 {@link FullHttpResponse}——头 + Content-Length + 正文；
 *       keep-alive 由构造传入的判定决定写完是否关连接。</li>
 *   <li><b>流式</b>（SSE，{@code write(last=false)} 多次）：首帧前先写响应行+头（**不带 Content-Length，
 *       也不带 Transfer-Encoding**），后续帧逐个 {@code HttpContent} 写出，{@link #finish()} 时关闭连接
 *       终结流——SSE 客户端（EventSource / fetch 流）只读流、不依赖消息边界，「连接关闭 = 流结束」
 *       与 Jetty 分块终结在客户端感知上等价。</li>
 * </ul>
 *
 * <p><b>HEAD 请求</b>：Content-Length 照常给出（协议要求与 GET 一致），正文清空——对齐 Jetty 的 HEAD 处理。</p>
 *
 * <p>业务跑在虚拟线程上，{@code writeAndFlush} 可从任意线程调用（Netty 内部切换回 EventLoop）——
 * EventLoop 不被业务阻塞（规范 §4）。</p>
 *
 * @author aspinacher
 * @since 2026-11-18
 */
final class NettyResponseSink implements HttpResponseSink {

    private static final Logger log = LoggerFactory.getLogger(NettyResponseSink.class);

    /** 该连接是否为 SSE 流式（首帧 last=false 时标记；IdleKiller 据此豁免读空闲回收）。 */
    static final io.netty.util.AttributeKey<Boolean> SSE_MARK =
            io.netty.util.AttributeKey.valueOf("orbit-sse");

    private final ChannelHandlerContext ctx;
    private final boolean keepAlive;
    private final boolean headRequest;

    private final Map<String, String> headers = new LinkedHashMap<>();
    private int status = 200;
    private boolean headWritten = false;
    private boolean finished = false;

    NettyResponseSink(ChannelHandlerContext ctx, boolean keepAlive, boolean headRequest) {
        this.ctx = ctx;
        this.keepAlive = keepAlive;
        this.headRequest = headRequest;
    }

    @Override
    public void setStatus(int status) {
        this.status = status;
    }

    @Override
    public void putHeader(String name, String value) {
        headers.put(name, value);
    }

    @Override
    public void write(boolean last, ByteBuffer buffer, Runnable onSuccess, Consumer<Throwable> onFailure) {
        if (finished) {
            return;
        }
        try {
            if (last) {
                writeOnce(buffer, onSuccess, onFailure);
            } else {
                writeStreamed(buffer, onSuccess, onFailure);
            }
        } catch (Exception ex) {
            log.warn("响应写出失败：{}", ex.getMessage());
            if (onFailure != null) {
                onFailure.accept(ex);
            }
        }
    }

    /** 一次性响应：组装完整 {@link FullHttpResponse}（含 Content-Length）。 */
    private void writeOnce(ByteBuffer buffer, Runnable onSuccess, Consumer<Throwable> onFailure) {
        ByteBuf body = headRequest ? Unpooled.EMPTY_BUFFER : Unpooled.wrappedBuffer(buffer);
        FullHttpResponse response = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1,
                HttpResponseStatus.valueOf(status), body);
        for (Map.Entry<String, String> header : headers.entrySet()) {
            response.headers().add(header.getKey(), header.getValue());
        }
        response.headers().set(HttpHeaderNames.CONTENT_LENGTH, buffer.remaining());
        if (!keepAlive) {
            response.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.CLOSE);
        }
        io.netty.channel.ChannelFuture future = ctx.writeAndFlush(response);
        attach(future, onSuccess, onFailure, !keepAlive);
    }

    /** 流式（SSE）：首帧前提交响应行+头（无长度信息，以连接关闭终结），随后逐帧写。 */
    private void writeStreamed(ByteBuffer buffer, Runnable onSuccess, Consumer<Throwable> onFailure) {
        if (!headWritten) {
            headWritten = true;
            ctx.channel().attr(SSE_MARK).set(Boolean.TRUE);
            io.netty.handler.codec.http.HttpResponse head = new DefaultHttpResponse(
                    HttpVersion.HTTP_1_1, HttpResponseStatus.valueOf(status));
            for (Map.Entry<String, String> header : headers.entrySet()) {
                head.headers().add(header.getKey(), header.getValue());
            }
            head.headers().set(HttpHeaderNames.CONNECTION, HttpHeaderValues.CLOSE);
            ctx.writeAndFlush(head);
        }
        io.netty.channel.ChannelFuture future = ctx.writeAndFlush(
                new DefaultHttpContent(Unpooled.wrappedBuffer(buffer.duplicate())));
        attach(future, onSuccess, onFailure, false);
    }

    private void attach(io.netty.channel.ChannelFuture future, Runnable onSuccess,
                        Consumer<Throwable> onFailure, boolean closeAfter) {
        future.addListener(f -> {
            if (f.isSuccess()) {
                if (closeAfter) {
                    ctx.close();
                }
                if (onSuccess != null) {
                    onSuccess.run();
                }
            } else if (onFailure != null) {
                onFailure.accept(f.cause());
            }
        });
    }

    /** 流式完结：关闭连接（客户端读到 EOF，即 SSE 流结束）。幂等。 */
    @Override
    public void finish() {
        if (!finished) {
            finished = true;
            ctx.close();
        }
    }

    /** 异常完结：直接关闭连接。幂等。 */
    @Override
    public void fail(Throwable error) {
        if (!finished) {
            finished = true;
            log.debug("响应异常完结，关闭连接：{}", String.valueOf(error.getMessage()));
            ctx.close();
        }
    }
}
