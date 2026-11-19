package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.spi.SseSink;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * 一条 SSE 连接：把 {@link SseSink#send} 的帧按顺序写成 Jetty 的分块响应。
 *
 * <p><b>异步串行写</b>：HTTP 响应不允许并发写，故同一时刻只允许一个在途写，其余进队列，
 * 写回调里接着泵下一个。任何一次写失败（客户端断开 / 超时）即视为连接关闭：跑清理、完结响应。</p>
 *
 * <p>连接建立即先送一帧 `retry:`，让浏览器（或 fetch 流读取方）立刻拿到首字节。</p>
 *
 * @author aspinacher
 * @since 2026-10-14
 */
final class SseConnection implements SseSink {

    private static final Logger log = LoggerFactory.getLogger(SseConnection.class);
    private static final byte[] RETRY = "retry: 3000\n\n".getBytes(StandardCharsets.UTF_8);
    private static final byte[] PING = ": ping\n\n".getBytes(StandardCharsets.UTF_8);

    private final HttpResponseSink sink;
    private final ObjectMapper json;

    private final Object lock = new Object();
    private final Deque<ByteBuffer> pending = new ArrayDeque<>();
    private final List<Runnable> cleanups = new ArrayList<>();
    private boolean writing = false;
    private boolean closed = false;

    SseConnection(HttpResponseSink sink, ObjectMapper json) {
        this.sink = sink;
        this.json = json;
        sink.putHeader("Content-Type", "text/event-stream; charset=utf-8");
        sink.putHeader("Cache-Control", "no-cache");
        sink.putHeader("Connection", "keep-alive");
        sink.putHeader("X-Accel-Buffering", "no");
        enqueue(ByteBuffer.wrap(RETRY));
    }

    /** 注册连接结束时的清理（退订 / 停心跳等）。若已关闭则立即执行。可注册多个。 */
    void onClose(Runnable cleanup) {
        if (cleanup == null) {
            return;
        }
        boolean runNow;
        synchronized (lock) {
            runNow = closed;
            if (!runNow) {
                cleanups.add(cleanup);
            }
        }
        if (runNow) {
            safeRun(cleanup);
        }
    }

    @Override
    public void send(String event, Object data) {
        StringBuilder frame = new StringBuilder();
        if (event != null && !event.isEmpty()) {
            frame.append("event: ").append(event).append('\n');
        }
        frame.append("data: ").append(toJson(data)).append("\n\n");
        enqueue(ByteBuffer.wrap(frame.toString().getBytes(StandardCharsets.UTF_8)));
    }

    /** 心跳：写一条注释行保活（长连接空闲会被中间层掐断）。 */
    void ping() {
        enqueue(ByteBuffer.wrap(PING));
    }

    /** 关闭：跑清理、完结请求回调。幂等。 */
    void close() {
        close(null);
    }

    private void close(Throwable error) {
        List<Runnable> toRun;
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            pending.clear();
            toRun = new ArrayList<>(cleanups);
            cleanups.clear();
        }
        for (Runnable cleanup : toRun) {
            safeRun(cleanup);
        }
        if (error != null) {
            sink.fail(error);
        } else {
            sink.finish();
        }
    }

    private String toJson(Object data) {
        if (data == null) {
            return "{}";
        }
        try {
            // SSE 的 data 是逐行协议：把 JSON 里的换行压掉，保证一帧一行
            return json.writeValueAsString(data).replace("\n", " ");
        } catch (Exception ex) {
            return "{}";
        }
    }

    private void enqueue(ByteBuffer buffer) {
        synchronized (lock) {
            if (closed) {
                return;
            }
            pending.add(buffer);
            if (writing) {
                return;
            }
            writing = true;
        }
        pump();
    }

    /** 泵：取队首写出去，回调里继续；队列空则停（置 writing=false）。 */
    private void pump() {
        ByteBuffer buffer;
        synchronized (lock) {
            if (closed) {
                writing = false;
                return;
            }
            buffer = pending.poll();
            if (buffer == null) {
                writing = false;
                return;
            }
        }
        sink.write(false, buffer, this::pump, this::close);
    }

    private static void safeRun(Runnable cleanup) {
        try {
            cleanup.run();
        } catch (Exception ex) {
            log.warn("SSE 连接清理失败：{}", ex.getMessage());
        }
    }
}
