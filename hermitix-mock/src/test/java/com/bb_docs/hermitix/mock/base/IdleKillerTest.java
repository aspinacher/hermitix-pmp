package com.bb_docs.hermitix.mock.server.base;

import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.timeout.IdleStateEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 读空闲回收（生产护栏）验证：超时事件触发即关连接；透传读写零影响；
 * idleSeconds=0 完全关闭检测（兼容纯长连接场景）。
 */
class IdleKillerTest {

    /** 最小 bootstrap 实现类（只暴露 idleKiller 供测试）。 */
    private static final class Probe extends AbstractNettyServerBootstrap<AbstractGroovyScriptEngine> {
        Probe(int idleSeconds) {
            super(10001, null, null, null, idleSeconds);
        }
        @Override protected void configurePipeline(io.netty.channel.ChannelPipeline p) { }
        @Override protected String serverName() { return "PROBE"; }
    }

    @Test
    @DisplayName("读空闲超时：IdleStateEvent 触发后连接被关闭")
    void idleClosesConnection() {
        Probe probe = new Probe(1);
        EmbeddedChannel ch = new EmbeddedChannel(true, true);
        // 直接把 idleKiller 挂进嵌入式通道，手动喂事件（EmbeddedChannel 不真走 tick）
        ch.pipeline().addLast("idle-killer", probe.idleKiller);
        assertTrue(ch.isOpen());
        ch.pipeline().fireUserEventTriggered(
            IdleStateEvent.READER_IDLE_STATE_EVENT);
        assertFalse(ch.isOpen(), "读空闲事件后连接应被关闭");
    }

    @Test
    @DisplayName("非空闲事件：透传不误关（writerIdle 不触发关闭）")
    void otherEventsPassThrough() {
        Probe probe = new Probe(1);
        EmbeddedChannel ch = new EmbeddedChannel(true, true);
        ch.pipeline().addLast("idle-killer", probe.idleKiller);
        ch.pipeline().fireUserEventTriggered(
            IdleStateEvent.WRITER_IDLE_STATE_EVENT);
        assertTrue(ch.isOpen(), "写空闲不应触发关闭（本护栏只回收读空闲）");
        ch.finishAndReleaseAll();
    }
}
