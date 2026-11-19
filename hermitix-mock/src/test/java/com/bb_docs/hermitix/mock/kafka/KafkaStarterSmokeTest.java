package com.bb_docs.hermitix.mock.server.kafka;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.Socket;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Kafka 双端口最小复现（M03c）：直接起 Starter，验证协议端口 + 查询端口都 LISTEN。
 */
class KafkaStarterSmokeTest {

    @Test
    @DisplayName("Starter 起两个端口：19092 协议 + 19093 查询")
    void startsBothPorts() throws Exception {
        KafkaServerStarter starter = new KafkaServerStarter();
        starter.start();
        try {
            boolean proto = awaitPort(19092, 5000);
            boolean query = awaitPort(19093, 5000);
            assertTrue(proto, "协议端口 19092 应 LISTEN");
            assertTrue(query, "查询端口 19093 应 LISTEN");
        } finally {
            starter.stop();
        }
    }

    /** 轮询等待端口 LISTEN（starter.start 后 bind 在后台线程）。 */
    private static boolean awaitPort(int port, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            try (Socket s = new Socket("127.0.0.1", port)) {
                return true;
            } catch (Exception e) {
                Thread.sleep(50);
            }
        }
        return false;
    }

    private static boolean listening(int port) throws Exception {
        try (Socket s = new Socket("127.0.0.1", port)) {
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
