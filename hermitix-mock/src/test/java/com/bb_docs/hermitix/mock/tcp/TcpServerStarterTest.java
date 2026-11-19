package com.bb_docs.hermitix.mock.server.tcp;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TCP 启动器的轻量生命周期：初始无端口、对未监听端口的手动停止应报错、shutdown 释放资源。
 * （真实端口建立/拆除由需要 socket 的集成测试覆盖。）
 */
class TcpServerStarterTest {

    @Test
    @DisplayName("初始无端口；stopPort 未监听应报错；shutdown 正常释放")
    void noPortsInitially_andStopPortThrows() {
        TcpServerStarter starter = new TcpServerStarter();
        try {
            assertTrue(starter.portStates().isEmpty(), "启动前不应有任何端口");
            assertThrows(IllegalStateException.class, () -> starter.stopPort(19000),
                "对未监听端口的手动停止应报错");
        } finally {
            starter.stop();
        }
    }

    @Test
    @DisplayName("startPort 对无配置端口应报错")
    void startPortWithoutConfigThrows() {
        TcpServerStarter starter = new TcpServerStarter();
        try {
            assertThrows(IllegalStateException.class, () -> starter.startPort(19001),
                "无可用配置的端口手动启动应报错");
        } finally {
            starter.stop();
        }
    }

    @Test
    @DisplayName("组 codec 未给 maxBodyLength ⇒ 补全局默认；组内配置优先")
    void defaultMaxBodyApplied() {
        assertEquals(999, ((Number) TcpServerStarter.applyDefaultMaxBody(null, 999)
            .get("maxBodyLength")).intValue(), "缺配置时补全局默认");
        assertEquals(999, ((Number) TcpServerStarter.applyDefaultMaxBody(java.util.Map.of(), 999)
            .get("maxBodyLength")).intValue());
        assertEquals(5, ((Number) TcpServerStarter.applyDefaultMaxBody(
            java.util.Map.of("maxBodyLength", 5), 999).get("maxBodyLength")).intValue(),
            "组内显式配置应优先于全局默认");
    }
}
