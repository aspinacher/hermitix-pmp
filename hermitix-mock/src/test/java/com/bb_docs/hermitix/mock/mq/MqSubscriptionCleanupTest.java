package com.bb_docs.hermitix.mock.server.mq;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.mq.codec.StompFrame;
import io.netty.channel.ChannelId;
import io.netty.channel.DefaultChannelId;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 订阅表生命周期单测（M-2，EmbeddedChannel 级）：
 * SUBSCRIBE 落表 → UNSUBSCRIBE 摘除 → **断连 channelInactive 增量清理**（只删本连接、
 * 空表删键）；投递侧 `isActive` 过滤由集成测试覆盖，此处聚焦表本身的键生命周期。
 *
 * <p>注意：EmbeddedChannel 无参构造共享静态 ChannelId（asLongText 恒为 "embedded"），
 * 而订阅键含连接标识——多 channel 用例**必须**注入唯一 id（生产 NioSocketChannel 天然唯一）。
 */
class MqSubscriptionCleanupTest {

    /** 订阅帧（destination + 可选 id）。 */
    private static StompFrame subFrame(String destination, String id) {
        StompFrame f = new StompFrame("SUBSCRIBE");
        f.setHeader("destination", destination);
        f.setHeader("id", id);
        return f;
    }

    /** 处理器共享一张外部注入的订阅表——这正是 bootstrap 的装配方式（可观测）。 */
    private static EmbeddedChannel channel(Map<String, Map<String, MqServerHandler.Sub>> subs) {
        // 引擎传 null：SUBSCRIBE/UNSUBSCRIBE/断连路径不触碰交易匹配
        MqServerHandler handler = new MqServerHandler(null, subs,
            new ScriptExecutor(), new Metrics("mqServer", "test", "0"));
        return new EmbeddedChannel(DefaultChannelId.newInstance(), handler);
    }

    @Test
    @DisplayName("SUBSCRIBE 落表 → UNSUBSCRIBE 按本连接订阅 id 摘除、空表删键")
    void subscribeThenUnsubscribeRemovesKey() {
        Map<String, Map<String, MqServerHandler.Sub>> subs = new ConcurrentHashMap<>();
        EmbeddedChannel ch = channel(subs);

        ch.writeInbound(subFrame("/queue/a", "s0"));
        assertEquals(1, subs.get("/queue/a").size(), "订阅应落表");

        StompFrame unsub = new StompFrame("UNSUBSCRIBE");
        unsub.setHeader("destination", "/queue/a");
        unsub.setHeader("id", "s0");
        ch.writeInbound(unsub);
        assertFalse(subs.containsKey("/queue/a"), "唯一订阅退订后应整键删除（不累积空目的地）");
        ch.finishAndReleaseAll();
    }

    @Test
    @DisplayName("断连（channelInactive）：只清本连接的订阅，其它连接不受影响")
    void channelInactiveCleansOnlyOwnSubscriptions() {
        Map<String, Map<String, MqServerHandler.Sub>> shared = new ConcurrentHashMap<>();
        EmbeddedChannel alice = channel(shared);
        EmbeddedChannel bob = channel(shared);

        alice.writeInbound(subFrame("/queue/shared", "s0"));
        bob.writeInbound(subFrame("/queue/shared", "s0"));   // 与 alice 同 id——订阅键含连接标识，互不覆盖
        assertEquals(2, shared.get("/queue/shared").size(), "两连接同 id 订阅应共存（键含连接标识）");

        alice.close().syncUninterruptibly();   // 触发 alice 的 channelInactive
        assertEquals(1, shared.get("/queue/shared").size(), "断连只清本连接订阅");
        assertTrue(shared.get("/queue/shared").values().stream()
            .allMatch(s -> s.channel() == bob), "bob 的订阅应原样保留");

        bob.close().syncUninterruptibly();
        assertFalse(shared.containsKey("/queue/shared"), "最后一个连接断开后应删目的地键");
    }

    @Test
    @DisplayName("断连清理：同连接订阅多个目的地，全部摘除且各键回收")
    void channelInactiveRemovesAllDestinationsOfThatChannel() {
        Map<String, Map<String, MqServerHandler.Sub>> subs = new ConcurrentHashMap<>();
        EmbeddedChannel ch = channel(subs);

        ch.writeInbound(subFrame("/queue/x", "s1"));
        ch.writeInbound(subFrame("/topic/y", "s2"));
        assertEquals(2, subs.size(), "两个目的地各一个键");

        ch.close().syncUninterruptibly();
        assertTrue(subs.isEmpty(), "断连后本连接的全部目的地订阅应被清理");
    }
}
