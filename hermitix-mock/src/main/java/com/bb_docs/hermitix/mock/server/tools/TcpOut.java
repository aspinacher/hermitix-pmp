package com.bb_docs.hermitix.mock.server.tools;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * 出站 TCP 调用（脚本 {@code request.tools.tcp}）：发字节收字节。
 *
 * <p>典型用途：JOB 脚本调银行前置/中间件的裸 TCP 接口（行长报文、无 HTTP 语义）。
 * 与 {@link HttpOut} 的分工：HTTP 走应用层协议，TCP 走**字节流**——银行报文常用
 * 「4 字节长度 + 报文体」这类自定义分帧，故提供两个形态：
 * <ul>
 *   <li>{@link #send(String, int, byte[], int, int)} —— 发完即读（读满 {@code expectedBytes}
 *       或超时）；</li>
 *   <li>{@link #sendWithLengthPrefix(String, int, byte[], int, int)} —— 发完按「4 字节大端长度头」
 *       读一个完整帧（银行长度前缀报文最常见）。</li>
 * </ul>
 *
 * <p>连接**每次调用即建即关**（脚本在业务池并发执行，长持有连接会占满对端连接数）。
 * 用 JDK {@link Socket}（标准库，零依赖）。
 */
public final class TcpOut {

    /** 缺省读超时（毫秒）。 */
    public static final int DEFAULT_TIMEOUT_MS = 10_000;

    public TcpOut() {
    }

    /**
     * 发字节并按长度读取响应。
     *
     * @param host         目标主机
     * @param port         目标端口
     * @param payload      发送内容
     * @param expectedBytes 期望读到的字节数（<=0 表示读到流结束）
     * @param timeoutMs    连接与读超时（毫秒；<=0 用 {@link #DEFAULT_TIMEOUT_MS}）
     * @return 响应字节
     */
    public byte[] send(String host, int port, byte[] payload, int expectedBytes, int timeoutMs) {
        int timeout = timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS;
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("TCP host 不能为空");
        }
        if (port <= 0 || port > 65535) {
            throw new IllegalArgumentException("TCP port 非法: " + port);
        }
        byte[] data = payload == null ? new byte[0] : payload;
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), timeout);
            socket.setSoTimeout(timeout);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            out.write(data);
            out.flush();
            return readBytes(socket.getInputStream(), expectedBytes);
        } catch (IOException e) {
            throw new IllegalStateException("出站 TCP 调用失败 " + host + ":" + port + ": " + e.getMessage(), e);
        }
    }

    /** 文本便捷形态：按 UTF-8 收发。 */
    public String sendText(String host, int port, String payload, int expectedBytes, int timeoutMs) {
        byte[] req = payload == null ? new byte[0] : payload.getBytes(StandardCharsets.UTF_8);
        return new String(send(host, port, req, expectedBytes, timeoutMs), StandardCharsets.UTF_8);
    }

    /**
     * 发字节并按「4 字节大端长度头」读一个完整帧（银行长度前缀报文）。
     *
     * @param maxFrameBytes 单帧上限（防止对端发来畸形长度头把内存吃光）
     */
    public byte[] sendWithLengthPrefix(String host, int port, byte[] payload,
                                       int maxFrameBytes, int timeoutMs) {
        int timeout = timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS;
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("TCP host 不能为空");
        }
        if (port <= 0 || port > 65535) {
            throw new IllegalArgumentException("TCP port 非法: " + port);
        }
        byte[] data = payload == null ? new byte[0] : payload;
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), timeout);
            socket.setSoTimeout(timeout);
            DataOutputStream out = new DataOutputStream(socket.getOutputStream());
            out.write(data);
            out.flush();
            DataInputStream in = new DataInputStream(socket.getInputStream());
            int len = in.readInt();     // 4 字节大端长度头
            if (len < 0 || (maxFrameBytes > 0 && len > maxFrameBytes)) {
                throw new IllegalStateException("TCP 响应长度头非法: " + len
                    + "（上限 " + maxFrameBytes + "）");
            }
            byte[] frame = new byte[len];
            in.readFully(frame);
            return frame;
        } catch (IOException e) {
            throw new IllegalStateException("出站 TCP 调用失败 " + host + ":" + port + ": " + e.getMessage(), e);
        }
    }

    /** 读满 expectedBytes 或到流结束（expectedBytes<=0 时读到结束）。 */
    private static byte[] readBytes(java.io.InputStream in, int expectedBytes) throws IOException {
        if (expectedBytes > 0) {
            byte[] buf = new byte[expectedBytes];
            int read = 0;
            while (read < expectedBytes) {
                int n = in.read(buf, read, expectedBytes - read);
                if (n < 0) {
                    break;   // 对端提前关闭：返回已读部分
                }
                read += n;
            }
            if (read == expectedBytes) {
                return buf;
            }
            byte[] partial = new byte[read];
            System.arraycopy(buf, 0, partial, 0, read);
            return partial;
        }
        return in.readAllBytes();
    }
}
