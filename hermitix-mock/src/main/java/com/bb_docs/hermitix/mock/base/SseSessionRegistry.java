package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.contract.SseBroadcast;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.handler.codec.http.DefaultHttpContent;
import io.netty.handler.codec.http.LastHttpContent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@link SseBroadcast} 实现：组级 SSE 会话注册表（**Channel 对象为 key**——identity 语义，
 * 对齐 {@link WsSessionRegistry}；不用 channelId：EmbeddedChannel 等实现的 id 可能重复）。
 *
 * <p>推送格式为 SSE 帧：{@code data: <文本>\n\n}（无 data 时发注释行 {@code : ping\n\n}
 * 作心跳）。**走 chunked 分帧**：连接建立时响应已声明 {@code Transfer-Encoding: chunked}
 * （见 HttpServerHandler#handleSse），故事件必须以 {@link DefaultHttpContent} 写出
 * （编码器补 chunk 长度头），直接写裸 ByteBuf 会破坏 chunk 结构。
 *
 * <p>挂在 {@link Group} 上（组内闭环）；组卸载/重建时 {@link #close()} 清表——
 * **不关闭连接**（连接由 pipeline 生命周期管理）。broadcast 时对已失效连接就地清理并跳过。
 */
public final class SseSessionRegistry implements SseBroadcast {

    private static final Logger log = LoggerFactory.getLogger(SseSessionRegistry.class);

    private final ConcurrentHashMap<Channel, Channel> clients = new ConcurrentHashMap<>();

    /** 长连接建立后注册（断连时以同一 Channel 对象摘除）。 */
    public void register(Channel channel) {
        if (channel != null) {
            clients.put(channel, channel);
        }
    }

    /** 断连时摘除。 */
    public void unregister(Channel channel) {
        if (channel != null) {
            clients.remove(channel);
        }
    }

    @Override
    public int broadcast(String text) {
        return sendRaw("data: " + (text != null ? text : "") + "\n\n");
    }

    /** 推送原始 SSE 帧（调用方自定 data/event/id 行）——chunked 分帧写出。 */
    public int sendRaw(String frame) {
        if (clients.isEmpty()) {
            return 0;
        }
        int sent = 0;
        List<Channel> dead = new ArrayList<>();
        for (Channel ch : clients.keySet()) {
            if (ch.isActive()) {
                try {
                    ch.writeAndFlush(new DefaultHttpContent(Unpooled.copiedBuffer(
                        frame, StandardCharsets.UTF_8)));
                    sent++;
                } catch (Exception ex) {
                    log.warn("SSE 推送失败，摘除连接: {}", ex.toString());
                    dead.add(ch);
                }
            } else {
                dead.add(ch);
            }
        }
        for (Channel ch : dead) {
            clients.remove(ch);
        }
        return sent;
    }

    /** 心跳（注释行——SSE 客户端不显示内容但保活）。 */
    public int ping() {
        return sendRaw(": ping\n\n");
    }

    /** 结束 SSE 流（空 terminating chunk——客户端按 EOF 收尾）。 */
    public int finish() {
        if (clients.isEmpty()) {
            return 0;
        }
        int sent = 0;
        List<Channel> dead = new ArrayList<>();
        for (Channel ch : clients.keySet()) {
            if (ch.isActive()) {
                try {
                    ch.writeAndFlush(LastHttpContent.EMPTY_LAST_CONTENT);
                    sent++;
                } catch (Exception ex) {
                    dead.add(ch);
                }
            } else {
                dead.add(ch);
            }
        }
        for (Channel ch : dead) {
            clients.remove(ch);
        }
        return sent;
    }

    @Override
    public int clientCount() {
        return clients.size();
    }

    /** 组卸载/重建时清空（连接不关——归连接自身生命周期）。 */
    public void close() {
        clients.clear();
    }
}
