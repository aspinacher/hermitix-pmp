package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.contract.WsBroadcast;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.handler.codec.http.websocketx.TextWebSocketFrame;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@link WsBroadcast} 实现：组级 WS 会话注册表（**Channel 对象为 key**——identity 语义；
 * 不用 channelId：EmbeddedChannel 等实现的 id 可能重复，会互相覆盖）。
 *
 * <p>挂在 {@link Group} 上（组内闭环）；组卸载/重建时 {@link #close()} 清表——
 * **不关闭连接**（连接由 pipeline 生命周期管理，热加载后旧连接断开、新连接注册新表）。
 * broadcast 时对已失效连接（不可写/已关闭）**就地清理**并跳过，返回真实送达数。
 */
public final class WsSessionRegistry implements WsBroadcast {

    private static final Logger log = LoggerFactory.getLogger(WsSessionRegistry.class);

    private final ConcurrentHashMap<Channel, Channel> clients = new ConcurrentHashMap<>();

    /** 握手成功后注册（断连时以同一 Channel 对象摘除）。 */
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
        if (clients.isEmpty()) {
            return 0;
        }
        int sent = 0;
        List<Channel> dead = new ArrayList<>();
        for (Channel ch : clients.keySet()) {
            if (ch.isActive()) {
                try {
                    ch.writeAndFlush(new TextWebSocketFrame(Unpooled.wrappedBuffer(
                        (text != null ? text : "").getBytes(java.nio.charset.StandardCharsets.UTF_8))));
                    sent++;
                } catch (Exception ex) {
                    log.warn("WS 推送失败，摘除连接: {}", ex.toString());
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
