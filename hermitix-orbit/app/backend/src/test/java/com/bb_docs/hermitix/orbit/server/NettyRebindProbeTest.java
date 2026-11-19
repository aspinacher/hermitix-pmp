package com.bb_docs.hermitix.orbit.server;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Netty 停机「端口确定性释放」探针（hermitix-mock adr/D6 的教训移植）：
 *
 * <p>Netty 4.2 + JDK25 下 {@code close()} 异步即返，「已停止」先于套接字真正释放——
 * 固定端口**快速重绑**必撞 {@code Address already in use}。本探针机械复验修复：
 * {@code stop()} 返回后，同端口**立即**重绑必须成功（{@code syncUninterruptibly} 的语义就是
 * 「返回 = 端口已让出」）。探针只起停引擎、不发业务请求，handler 传 null（不触碰）。</p>
 *
 * @author aspinacher
 * @since 2026-11-18
 */
class NettyRebindProbeTest {

    /** 测试专用端口：固定（重绑语义要求固定端口），避开常用段。 */
    private static final int PROBE_PORT = 18093;

    @Test
    void stopReleasesPortForImmediateRebind() throws Exception {
        assertEquals("netty", new PlatformConfig().serverEngine, "SERVER_ENGINE 默认应为 netty");
        OrbitServer first = NettyHttpServer.start(PROBE_PORT, null);
        assertEquals(PROBE_PORT, first.port());
        first.stop();
        // stop() 返回即端口已释放——立即重绑是修复语义的试金石
        OrbitServer second = NettyHttpServer.start(PROBE_PORT, null);
        second.stop();
        assertEquals(PROBE_PORT, second.port());
    }
}
