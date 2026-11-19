package com.bb_docs.hermitix.mock.server.tools;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 工具库补齐测试（《13》T7 出站 TCP / T3 按域填充）：
 * <ul>
 *   <li>出站 TCP：本地临时服务端真收发（文本形态 + 4 字节大端长度头形态）</li>
 *   <li>按域填充：混合方向/字符（账号左补零 + 户名右补空格）</li>
 * </ul>
 */
class ScriptToolsNetTest {

    @Test
    @DisplayName("出站 TCP：文本形态收发（本地临时服务端）")
    void tcpTextRoundTrip() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            int port = server.getLocalPort();
            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                pool.submit(() -> {
                    try (Socket s = server.accept()) {
                        DataInputStream in = new DataInputStream(s.getInputStream());
                        byte[] req = new byte[5];
                        in.readFully(req);
                        OutputStream out = s.getOutputStream();
                        out.write("WORLD".getBytes(StandardCharsets.UTF_8));
                        out.flush();
                    } catch (Exception ignored) {
                    }
                });
                TcpOut tcp = new TcpOut();
                String resp = tcp.sendText("127.0.0.1", port, "HELLO", 5, 3000);
                assertEquals("WORLD", resp);
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    @DisplayName("出站 TCP：4 字节大端长度头帧（银行长度前缀报文）")
    void tcpLengthPrefixedFrame() throws Exception {
        try (ServerSocket server = new ServerSocket(0)) {
            int port = server.getLocalPort();
            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                pool.submit(() -> {
                    try (Socket s = server.accept()) {
                        DataInputStream in = new DataInputStream(s.getInputStream());
                        byte[] req = new byte[3];
                        in.readFully(req);
                        DataOutputStream out = new DataOutputStream(s.getOutputStream());
                        byte[] body = "BODY".getBytes(StandardCharsets.UTF_8);
                        out.writeInt(body.length);
                        out.write(body);
                        out.flush();
                    } catch (Exception ignored) {
                    }
                });
                TcpOut tcp = new TcpOut();
                byte[] frame = tcp.sendWithLengthPrefix("127.0.0.1", port,
                    "REQ".getBytes(StandardCharsets.UTF_8), 1024, 3000);
                assertEquals("BODY", new String(frame, StandardCharsets.UTF_8));
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    @DisplayName("出站 TCP：非法参数明确失败（不静默）")
    void tcpRejectsBadArgs() {
        TcpOut tcp = new TcpOut();
        assertThrows(IllegalArgumentException.class,
            () -> tcp.sendText("", 80, "x", 1, 100));
        assertThrows(IllegalArgumentException.class,
            () -> tcp.sendText("127.0.0.1", 0, "x", 1, 100));
    }

    @Test
    @DisplayName("按域填充：账号左补零 + 户名右补空格（逐域不同）")
    void fixedByFieldMixedPadding() {
        Payloads p = new Payloads();
        String out = p.jsonToFixedByField(
            "{\"acct\":\"6222\",\"name\":\"张三\"}", "acct:8:0;name:6");
        assertEquals("00006222" + "张三    ", out, "账号左补零、户名右补空格");
        // 显式方向与字符
        assertEquals("00006222", p.jsonToFixedByField(
            "{\"acct\":\"6222\"}", "acct:8:0L"));
        // 缺省右补空格（与 jsonToFixed 一致）
        assertEquals(p.jsonToFixed("{\"acct\":\"6222\"}", "acct:8"),
            p.jsonToFixedByField("{\"acct\":\"6222\"}", "acct:8"));
        // 非法规格明确失败
        assertThrows(IllegalArgumentException.class,
            () -> p.jsonToFixedByField("{}", "acct"));
        assertThrows(IllegalArgumentException.class,
            () -> p.jsonToFixedByField("{}", "acct:0"));
        assertThrows(IllegalArgumentException.class,
            () -> p.jsonToFixedByField("{}", "acct:8:0:XY"));   // 第 4 段方向位非法
    }
}
