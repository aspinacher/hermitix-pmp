package com.bb_docs.hermitix.orbit.data;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * **假 Redis 服务器**（纯 JDK socket，实现最小的 RESP2 子集）：PING / GET / SET / SETEX / DEL，
 * 其余命令一律回 `+OK`（AUTH / SELECT / CLIENT 等握手命令忽略即通）。
 * 供 {@link RedisCacheStoreTests} 把 {@code RedisCacheStore} 的读写 / 失效 / 探活真跑一遍。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
final class RedisTestServer implements Closeable {

    private final ServerSocket server;
    private final Map<String, String> store = new ConcurrentHashMap<>();
    private volatile boolean running = true;

    RedisTestServer() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        Thread accept = new Thread(this::acceptLoop, "fake-redis");
        accept.setDaemon(true);
        accept.start();
    }

    int port() {
        return server.getLocalPort();
    }

    String url(String db) {
        return "redis://127.0.0.1:" + port() + "/" + db;
    }

    @Override
    public void close() throws IOException {
        running = false;
        server.close();
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket socket = server.accept();
                Thread worker = new Thread(() -> serve(socket));
                worker.setDaemon(true);
                worker.start();
            } catch (IOException stopped) {
                return;
            }
        }
    }

    private void serve(Socket socket) {
        try (Socket open = socket; InputStream in = open.getInputStream(); OutputStream out = open.getOutputStream()) {
            while (true) {
                List<String> args = readCommand(in);
                if (args == null) {
                    return;
                }
                switch (args.get(0).toUpperCase()) {
                    case "PING" -> simple(out, "PONG");
                    case "GET" -> {
                        String value = store.get(args.get(1));
                        if (value == null) {
                            out.write("$-1\r\n".getBytes(StandardCharsets.UTF_8));
                        } else {
                            bulk(out, value);
                        }
                    }
                    case "SET" -> {
                        store.put(args.get(1), args.get(2));
                        simple(out, "OK");
                    }
                    case "SETEX" -> {
                        store.put(args.get(1), args.get(3));
                        simple(out, "OK");
                    }
                    case "DEL" -> integer(out, store.remove(args.get(1)) != null ? 1 : 0);
                    default -> simple(out, "OK");
                }
                out.flush();
            }
        } catch (IOException ignored) {
            // 连接关闭
        }
    }

    private static List<String> readCommand(InputStream in) throws IOException {
        int first = in.read();
        if (first < 0) {
            return null;
        }
        if (first != '*') {
            throw new IOException("期望数组，实得 " + (char) first);
        }
        int count = Integer.parseInt(readLine(in));
        List<String> args = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            if (in.read() != '$') {
                throw new IOException("期望批量串");
            }
            int length = Integer.parseInt(readLine(in));
            args.add(new String(in.readNBytes(length), StandardCharsets.UTF_8));
            in.readNBytes(2);   // 结尾 CRLF
        }
        return args;
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder text = new StringBuilder();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\r') {
                in.read();
                break;
            }
            text.append((char) b);
        }
        return text.toString();
    }

    private static void simple(OutputStream out, String value) throws IOException {
        out.write(("+" + value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    private static void bulk(OutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        out.write(("$" + bytes.length + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(bytes);
        out.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    private static void integer(OutputStream out, int value) throws IOException {
        out.write((":" + value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }
}
