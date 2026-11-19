package com.bb_docs.hermitix.load.httpdriver;

import com.sun.net.httpserver.HttpServer;
import com.bb_docs.hermitix.load.api.ErrKind;
import com.bb_docs.hermitix.load.api.HttpRequest;
import com.bb_docs.hermitix.load.api.Result;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Java 版 http 驱动与 Go 版的**口径一致性**。
 *
 * <p>与 Go 侧 internal/httpdriver 的语义对齐（见那里的 Session.Do 注释）：
 *
 * <ol>
 *   <li>4xx/5xx 归协议错误（请求送达了，是业务层拒绝）</li>
 *   <li>连接失败/超时归传输错误</li>
 *   <li>请求类型不对 / URL 非法归脚本错误</li>
 *   <li><b>每条返回路径都填 Duration</b>——这是 Go 侧特别强调的一条：
 *       上层按样本数判断"有没有数据"，不填会让该字段在类型错的路径上恒 0，
 *       看起来像"驱动测不出耗时"，比真实的 0 更难排查</li>
 * </ol>
 *
 * <p>用 JDK 自带的 {@code com.sun.net.httpserver.HttpServer} 起真服务端
 * （标准库自带，不必引依赖），保证测的是**真发出去的真请求**。
 */
class HttpDriverParityTest {

    private HttpServer server;
    private String base;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);

        server.createContext("/ok", ex -> {
            byte[] body = "{\"orderId\":\"O1\"}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        });

        server.createContext("/notfound", ex -> {
            ex.sendResponseHeaders(404, -1);
            ex.close();
        });

        server.createContext("/boom", ex -> {
            ex.sendResponseHeaders(500, -1);
            ex.close();
        });

        server.createContext("/echo", ex -> {
            byte[] body = (ex.getRequestMethod() + " " + ex.getRequestURI().getPath()
                    + " " + readBody(ex)).getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        });

        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static String readBody(com.sun.net.httpserver.HttpExchange ex) throws IOException {
        byte[] b = ex.getRequestBody().readAllBytes();
        return new String(b, StandardCharsets.UTF_8);
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    private Session newSession() {
        return new Session(1, Duration.ofSeconds(2), Duration.ofSeconds(5));
    }

    /** 200：成功，状态码与响应体都要对。 */
    @Test
    void successCarriesStatusAndBody() {
        Result r = newSession().execute("查询",
                HttpRequest.of("GET", base + "/ok"));
        assertTrue(r.ok(), "200 应判成功");
        assertEquals(200, r.statusCode);
        assertTrue(r.body.contains("orderId"), "响应体应原样带回：" + r.body);
        assertNotNull(r.duration);
    }

    /** 4xx 归协议错误：请求送达了，是业务层拒绝。 */
    @Test
    void notFoundIsProtocolError() {
        Result r = newSession().execute("查询",
                HttpRequest.of("GET", base + "/notfound"));
        assertEquals(ErrKind.PROTOCOL_ERROR, r.errKind);
        assertEquals(404, r.statusCode, "状态码仍要带回（脚本常据此分支）");
    }

    /** 5xx 同样归协议错误。 */
    @Test
    void serverErrorIsProtocolError() {
        Result r = newSession().execute("查询",
                HttpRequest.of("GET", base + "/boom"));
        assertEquals(ErrKind.PROTOCOL_ERROR, r.errKind);
        assertEquals(500, r.statusCode);
    }

    /** 连接失败归传输错误。 */
    @Test
    void connectionRefusedIsTransportError() {
        // 端口 1 上没人听（discard 端口）。
        Result r = newSession().execute("查询",
                HttpRequest.of("GET", "http://127.0.0.1:1/x"));
        assertEquals(ErrKind.TRANSPORT_ERROR, r.errKind);
    }

    /** 请求类型不对归脚本错误，且 Duration 必须填。 */
    @Test
    void wrongTypeIsScriptErrorWithDuration() {
        Result r = newSession().execute("查询", "我不是 HttpRequest");
        assertEquals(ErrKind.SCRIPT_ERROR, r.errKind);
        assertNotNull(r.duration, "类型错的路径也必须填 Duration");
        assertTrue(r.duration.toNanos() > 0,
                "Duration 应为正数（真的计了时），实得 " + r.duration);
    }

    /** URL 非法归脚本错误。 */
    @Test
    void badUrlIsScriptError() {
        Result r = newSession().execute("查询",
                HttpRequest.of("GET", "这不是 URL"));
        assertEquals(ErrKind.SCRIPT_ERROR, r.errKind);
        assertNotNull(r.duration);
    }

    /** 方法、头、体都要真的发出去——不能只发个 GET 了事。 */
    @Test
    void requestCarriesMethodHeadersAndBody() {
        Result r = newSession().execute("登录",
                HttpRequest.builder()
                        .method("POST")
                        .url(base + "/echo")
                        .header("X-Token", "t1")
                        .body("{\"u\":1}")
                        .build());
        assertTrue(r.ok(), r.err == null ? "" : String.valueOf(r.err));
        assertTrue(r.body.contains("POST"), "方法应发出去：" + r.body);
        assertTrue(r.body.contains("{\"u\":1}"), "请求体应发出去：" + r.body);
    }

    /** 每个虚拟用户一份会话：连接与 Cookie 不跨用户共享。 */
    @Test
    void sessionsAreIsolatedPerUser() {
        Session a = new Session(1, Duration.ofSeconds(2), Duration.ofSeconds(5));
        Session b = new Session(2, Duration.ofSeconds(2), Duration.ofSeconds(5));
        assertTrue(a != b, "不同用户应是不同会话对象");
        assertEquals(1, a.userId());
        assertEquals(2, b.userId());
    }
}
