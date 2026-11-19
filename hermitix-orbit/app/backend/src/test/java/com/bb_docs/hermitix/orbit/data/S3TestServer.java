package com.bb_docs.hermitix.orbit.data;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.Closeable;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * **假对象存储**（纯 JDK HttpServer，按路径存取）：PUT 存对象、GET 取、DELETE 删（幂等）。
 * 不校验 SigV4 签名——只为把 {@link S3FileStore} 的读写 / 删除 / 错误分支真跑一遍。
 * {@link #failWith(int)} 可让后续所有请求返回指定状态，用于覆盖失败分支。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
final class S3TestServer implements Closeable {

    private final HttpServer server;
    private final Map<String, byte[]> objects = new ConcurrentHashMap<>();
    private volatile int failStatus = 0;

    S3TestServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", this::handle);
        server.start();
    }

    int port() {
        return server.getAddress().getPort();
    }

    void failWith(int status) {
        failStatus = status;
    }

    void clearFail() {
        failStatus = 0;
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        // **先把请求体读干净再回包**（S-105 偶发失败的根因）：
        // PUT 带 body 时，若不等 body 送完就回包并关连接，客户端尚未发出的字节会触发 TCP RST，
        // 于是它读到的不是响应而是 IOException——`S3FileStore.send` 把 IOException 包成
        // IllegalStateException，测试便由「期望 500 → ApiException」偶发变成 IllegalStateException。
        // 排空后请求-响应在一条已完整收发的连接上完成，结果确定。
        byte[] requestBody = exchange.getRequestBody().readAllBytes();
        if (failStatus > 0) {
            respond(exchange, failStatus, new byte[0]);
            return;
        }
        String path = exchange.getRequestURI().getPath();
        switch (exchange.getRequestMethod()) {
            case "PUT" -> {
                objects.put(path, requestBody);
                respond(exchange, 200, new byte[0]);
            }
            case "GET" -> {
                byte[] body = objects.get(path);
                if (body == null) {
                    respond(exchange, 404, "no such key".getBytes(StandardCharsets.UTF_8));
                } else {
                    respond(exchange, 200, body);
                }
            }
            case "DELETE" -> {
                objects.remove(path);
                respond(exchange, 204, new byte[0]);
            }
            default -> respond(exchange, 200, new byte[0]);
        }
    }

    private static void respond(HttpExchange exchange, int status, byte[] body) throws IOException {
        // 明确 Connection: close：空体响应（-1）后服务器关连接，若不说清，客户端可能复用这条已关的连接
        // 而导致下一请求「header parser received no bytes」（本桩曾因此偶发失败）。
        exchange.getResponseHeaders().add("Connection", "close");
        if (body.length == 0) {
            exchange.sendResponseHeaders(status, -1);
        } else {
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
        }
        exchange.close();
    }
}
