package com.bb_docs.hermitix.mock.server.tcp;

import com.bb_docs.hermitix.mock.server.base.GroupEndpoint;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link TcpServerBootstrap} 的纯逻辑：构造默认值、端点变更判据、连接注册表
 * （不绑端口、不起事件循环——engine/线程组均传 null）。
 */
class TcpServerBootstrapTest {

    private static TcpServerBootstrap bootstrap(String groupName, String codecType,
                                                Map<String, Object> codecConfig) {
        return new TcpServerBootstrap(19001, null, null, null, groupName,
            codecType, codecConfig, "port", Map.of("portMapping", Map.of(19001, groupName)), null, null);
    }

    @Test
    @DisplayName("构造默认值：可选项全为 null ⇒ 回落 fixed-header / port，不 NPE")
    void nullOptionalsFallBack() {
        TcpServerBootstrap b = new TcpServerBootstrap(19001, null, null, null, "g",
            null, null, null, null, null, null);
        assertEquals("fixed-header", b.getCodecType(), "codecType 缺省为 fixed-header");
        assertEquals("iso8583", bootstrap("g", "iso8583", Map.of()).getCodecType(), "显式 codec 生效");
    }

    @Test
    @DisplayName("isEndpointChanged：codec 类型/配置或组名变化即判变更，全同则不变")
    void endpointChanged() {
        TcpServerBootstrap b = bootstrap("g", "iso8583", Map.of("lengthBias", 2));
        assertFalse(b.isEndpointChanged(new GroupEndpoint("g", 19001, "iso8583", Map.of("lengthBias", 2))),
            "完全相同不应判变更");
        assertTrue(b.isEndpointChanged(new GroupEndpoint("g", 19001, "length-prefixed", Map.of("lengthBias", 2))),
            "codec 类型变化应判变更");
        assertTrue(b.isEndpointChanged(new GroupEndpoint("g", 19001, "iso8583", Map.of("lengthBias", 3))),
            "codec 配置变化应判变更");
        assertTrue(b.isEndpointChanged(new GroupEndpoint("h", 19001, "iso8583", Map.of("lengthBias", 2))),
            "组名变化应判变更（端口在组间易主）");
    }

    @Test
    @DisplayName("连接注册表：注册 / 查询 / 注销")
    void connectionRegistry() {
        TcpServerBootstrap b = bootstrap("g", null, null);
        EmbeddedChannel ch = new EmbeddedChannel();
        try {
            b.registerConnection("c1", ch);
            assertSame(ch, b.getConnection("c1"), "应能按连接 id 查到");
            b.unregisterConnection("c1");
            assertNull(b.getConnection("c1"), "注销后应查不到");
        } finally {
            ch.finishAndReleaseAll();
        }
    }
}
