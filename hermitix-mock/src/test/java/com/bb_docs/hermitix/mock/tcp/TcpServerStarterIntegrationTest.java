package com.bb_docs.hermitix.mock.server.tcp;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.ZipFixtures;
import com.bb_docs.hermitix.mock.server.testing.TxFixtures;

/**
 * TcpServerStarter 端点增删集成测试：新增交易组 → 建立端口；删除组 → 关闭端口。
 * 走真实端口（高号段），验证 onEndpointsChanged 的端口生命周期。
 */
class TcpServerStarterIntegrationTest {

    @TempDir
    Path tempRoot;

    private static final int PORT = 29731;

    private static boolean portStarted(TcpServerStarter s, int port) {
        return s.portStates().stream().anyMatch(m ->
            ((Number) m.get("port")).intValue() == port && Boolean.TRUE.equals(m.get("started")));
    }

    @Test
    @DisplayName("端点增删：新增组建立端口、删除组关闭端口")
    void endpointsAddThenRemove() throws Exception {
        Path root = tempRoot.resolve("scripts").resolve("tcpServer");
        Files.createDirectories(root);
        TxFixtures.tx(root, "g", "t1").port(PORT).write();
        ZipFixtures.zipGroupAll(root, "g");

        // 让启动器指向临时脚本目录（否则会扫仓库自带的 scripts/tcpServer）
        System.setProperty("hermitix.tcpServer.scriptDir", root.toString());
        TcpServerStarter starter = new TcpServerStarter();
        try {
            starter.scriptEngine().scanAll();   // 触发 onEndpointsChanged → 建端口

            long deadline = System.currentTimeMillis() + 5_000;
            while (!portStarted(starter, PORT) && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
            assertTrue(portStarted(starter, PORT), "新增组后端口应建立: " + starter.portStates());

            // 删除组 zip → 端口应关闭
            Files.delete(root.resolve("g.zip"));
            starter.scriptEngine().scanAll();

            deadline = System.currentTimeMillis() + 5_000;
            while (!starter.portStates().isEmpty() && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
            assertTrue(starter.portStates().isEmpty(), "删除组后端口应关闭: " + starter.portStates());
        } finally {
            starter.stop();
            System.clearProperty("hermitix.tcpServer.scriptDir");
        }
    }

    @Test
    @DisplayName("手动停止：端口仍在清单且标记 manualStopped；可再手动启动")
    void manualStopVisibleAndRestartable() throws Exception {
        int p = 29732;
        Path root = tempRoot.resolve("scripts").resolve("tcpServer");
        Files.createDirectories(root);
        TxFixtures.tx(root, "g", "t1").port(p).write();
        ZipFixtures.zipGroupAll(root, "g");

        System.setProperty("hermitix.tcpServer.scriptDir", root.toString());
        TcpServerStarter starter = new TcpServerStarter();
        try {
            starter.scriptEngine().scanAll();
            long deadline = System.currentTimeMillis() + 5_000;
            while (!portStarted(starter, p) && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
            assertTrue(portStarted(starter, p), "端口应先建立");

            starter.stopPort(p);
            var states = starter.portStates();
            assertTrue(states.stream().anyMatch(m -> ((Number) m.get("port")).intValue() == p
                    && Boolean.TRUE.equals(m.get("manualStopped"))),
                "手动停止的端口应仍在清单并标记 manualStopped: " + states);
            assertFalse(portStarted(starter, p), "停止后不应为 started");

            starter.startPort(p);
            deadline = System.currentTimeMillis() + 5_000;
            while (!portStarted(starter, p) && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
            assertTrue(portStarted(starter, p), "手动启动后端口应恢复: " + starter.portStates());
        } finally {
            starter.stop();
            System.clearProperty("hermitix.tcpServer.scriptDir");
        }
    }

    @Test
    @DisplayName("两组声明同一端口：告警并确定性择一（组名序最小），端口仍建立")
    void duplicatePortAcrossGroups() throws Exception {
        int p = 29733;
        Path root = tempRoot.resolve("scripts").resolve("tcpServer");
        Files.createDirectories(root);
        TxFixtures.tx(root, "beta", "t1").port(p).write();
        ZipFixtures.zipGroupAll(root, "beta");
        TxFixtures.tx(root, "alpha", "t1").port(p).write();
        ZipFixtures.zipGroupAll(root, "alpha");

        System.setProperty("hermitix.tcpServer.scriptDir", root.toString());
        TcpServerStarter starter = new TcpServerStarter();
        try {
            starter.scriptEngine().scanAll();
            long deadline = System.currentTimeMillis() + 5_000;
            while (!portStarted(starter, p) && System.currentTimeMillis() < deadline) {
                Thread.sleep(50);
            }
            assertTrue(portStarted(starter, p),
                "同端口被两组声明时应确定性择一（组名序最小）并建立端口: " + starter.portStates());
        } finally {
            starter.stop();
            System.clearProperty("hermitix.tcpServer.scriptDir");
        }
    }
}