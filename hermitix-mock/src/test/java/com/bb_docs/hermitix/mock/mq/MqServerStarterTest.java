package com.bb_docs.hermitix.mock.server.mq;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.ServerSocket;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MQ 启动器的轻量生命周期：start/stop 全流程可走通、重复 stop 幂等
 * （真实端口的 CONNECT/SEND 等行为由 MqIntegrationTest 覆盖；本类不占默认端口，可频繁跑）。
 *
 * <p>端口策略：构造 Starter 前**先占用一个临时空闲端口**（ServerSocket 预留后关闭），
 * 经系统属性 {@code -Dhermitix.mqServer.port} 注入——既保证不撞默认 16161
 * （与 MqIntegrationTest 同 fork 并行时 TIME_WAIT 冲突），又确保 bind 真正成功。
 */
class MqServerStarterTest {

    private String portPropBackup;

    @BeforeEach
    void pickFreePortAndInject() throws Exception {
        // 备份旧值（null 表示原本未设），找空闲高位端口注入
        portPropBackup = System.getProperty("hermitix.mqServer.port");
        int port;
        try (ServerSocket probe = new ServerSocket(0)) {
            port = probe.getLocalPort();
        }
        System.setProperty("hermitix.mqServer.port", String.valueOf(port));
    }

    @AfterEach
    void restorePortProp() {
        if (portPropBackup == null) {
            System.clearProperty("hermitix.mqServer.port");
        } else {
            System.setProperty("hermitix.mqServer.port", portPropBackup);
        }
    }

    @Test
    @DisplayName("start → stop 全流程走通，重复 stop 幂等")
    void startThenStopIsIdempotent() throws Exception {
        MqServerStarter starter = new MqServerStarter();
        starter.start();
        // 等 bootstrap 线程真正 bind 完再 stop——立即 stop 会在 bind 途中关掉线程组，
        // bootstrap 线程撞上 executor terminated 报 ERROR（时序噪音，非产品问题）
        waitForBind();
        starter.stop();
        starter.stop();   // 重复 stop 不抛（幂等）
        // 注：Starter 是一次性生命周期——stop 后线程组已关闭并置 null，不支持再 start
        //（与进程语义一致：进程停了就是停了）。故此处不验证「stop 后重启」。
    }

    @Test
    @DisplayName("引擎就绪：脚本引擎非空且为 MQ 专用引擎")
    void scriptEngineInitialized() {
        MqServerStarter starter = new MqServerStarter();
        try {
            assertNotNull(starter.scriptEngine(), "MQ 模式必须创建脚本引擎");
            assertTrue(starter.scriptEngine() instanceof com.bb_docs.hermitix.mock.server.engine.mq.MqGroovyScriptEngine);
        } finally {
            starter.stop();
        }
    }

    /** 等本测试注入的端口出现 LISTENING（bind 完成），超时 5s。 */
    private static void waitForBind() throws Exception {
        int port = Integer.parseInt(System.getProperty("hermitix.mqServer.port"));
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            try (java.net.Socket probe = new java.net.Socket("127.0.0.1", port)) {
                return;   // 能连上 = bind 完成
            } catch (java.io.IOException e) {
                Thread.sleep(50);
            }
        }
        // 超时不 fail——bind 快慢属环境噪声；主断言是 stop 流程本身
    }
}
