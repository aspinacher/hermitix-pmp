package com.bb_docs.hermitix.load.tdm;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TDM 通道的协议与语义测试。
 *
 * <p>判据来自 Go 侧 {@code pkg/tdm} 与 {@code internal/agent} 的
 * tdmRepo / degradeTDM：三件事必须一致——取数协议（
 * {@code /api/data/acquire|release|health}）、每用户队列（共享会让一个
 * 用户取走另一个的数据）、租约归还（不还则 TDM 侧数据被占满）。
 *
 * <p><b>服务端是本测试现场起的</b>（JDK 自带的 HttpServer），不是外部依赖：
 * 判据是"发什么、回什么"，而不是"能连上一个真 TDM"。
 */
class TdmParityTest {

    private HttpServer server;
    private final Map<String, AtomicInteger> acquires = new ConcurrentHashMap<>();
    private final List<String> released = new ArrayList<>();
    private final AtomicInteger healthCalls = new AtomicInteger();
    /** 置 true 后 /acquire 返回 500（模拟 TDM 不可用）。 */
    private volatile boolean failing;
    /** 每次 acquire 返回的条数上限（模拟数据池有限）。 */
    private final AtomicInteger poolSize = new AtomicInteger(3);

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    private String startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/data/acquire", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, Object> req = com.bb_docs.hermitix.load.json.Json.parseObject(body);
            String set = com.bb_docs.hermitix.load.json.Json.strField(req, "set", "");
            acquires.computeIfAbsent(set, k -> new AtomicInteger()).incrementAndGet();
            if (failing) {
                respond(ex, 500, "{\"error\":\"tdm down\"}");
                return;
            }
            int count = 1;
            Object c = req.get("count");
            if (c instanceof Number n) {
                count = n.intValue();
            }
            int avail = Math.min(count, poolSize.get());
            StringBuilder recs = new StringBuilder("[");
            for (int i = 0; i < avail; i++) {
                if (i > 0) {
                    recs.append(',');
                }
                recs.append("{\"values\":{\"phone\":\"1380000000").append(i)
                        .append("\",\"set\":\"").append(set).append("\"}}");
            }
            recs.append(']');
            respond(ex, 200, "{\"records\":" + recs
                    + ",\"leaseId\":\"lease-" + set + "\",\"expireAt\":1794544477000}");
        });
        server.createContext("/api/data/release", ex -> {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, Object> req = com.bb_docs.hermitix.load.json.Json.parseObject(body);
            synchronized (released) {
                released.add(com.bb_docs.hermitix.load.json.Json.strField(req, "leaseId", ""));
            }
            respond(ex, 200, "{\"ok\":true}");
        });
        server.createContext("/api/health", ex -> {
            healthCalls.incrementAndGet();
            respond(ex, 200, "{\"ok\":true}");
        });
        server.start();
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private static void respond(com.sun.net.httpserver.HttpExchange ex, int code,
                                String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(code, b.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(b);
        }
    }

    /** acquire 解析：records 是嵌套的 {values:{...}}，leaseId 在顶层。 */
    @Test
    void acquireParsesNestedRecords() throws Exception {
        String url = startServer();
        Client c = new Client(url, "space1", "", 3000);
        Client.AcquireResult r = c.acquire("orders", 2, 7);

        assertEquals(2, r.records().size());
        assertEquals("lease-orders", r.leaseId());
        assertEquals("13800000000", r.records().get(0).values().get("phone"));
        assertEquals("orders", r.records().get(0).values().get("set"),
                "values 里的字段要能读到（嵌套解析）");
        assertEquals(1, acquires.get("orders").get());
    }

    /** release 把 leaseId 传回去（不还的话 TDM 侧数据被占满）。 */
    @Test
    void releaseSendsLease() throws Exception {
        String url = startServer();
        Client c = new Client(url, "space1", "", 3000);
        c.release("lease-abc");
        synchronized (released) {
            assertEquals(List.of("lease-abc"), released);
        }
    }

    /** 空 leaseId 不发请求（Go 的 Release 同一条短路）。 */
    @Test
    void releaseEmptyLeaseIsNoop() throws Exception {
        String url = startServer();
        Client c = new Client(url, "space1", "", 3000);
        c.release("");
        synchronized (released) {
            assertTrue(released.isEmpty(), "空租约不该发请求");
        }
    }

    /** 非 2xx 必须报错，且错误里带状态码（否则"取不到数"没有线索）。 */
    @Test
    void nonSuccessThrows() throws Exception {
        String url = startServer();
        failing = true;
        Client c = new Client(url, "s", "", 3000);
        IOException e = assertThrows(IOException.class, () -> c.acquire("x", 1, 0));
        assertTrue(e.getMessage().contains("500"), e.getMessage());
    }

    /** ping 打 /api/health（strict 模式启动前预检用）。 */
    @Test
    void pingHitsHealth() throws Exception {
        String url = startServer();
        new Client(url, "s", "", 3000).ping();
        assertEquals(1, healthCalls.get());
    }

    /** Queue：每用户独立，take 到空；leaseId 记住首批。 */
    @Test
    void queueIsPerUserAndTracksLease() {
        Queue q = new Queue();
        assertTrue(q.isEmpty());
        q.fill(List.of(new Client.Record(Map.of("a", "1")),
                new Client.Record(Map.of("a", "2"))), "L1");
        assertEquals(2, q.depth());
        assertNotNull(q.take());
        assertEquals(1, q.depth());
        assertEquals("L1", q.leaseId());
        q.markExhausted();
        assertTrue(q.exhausted());
    }

    /** 空批次即视为耗尽（"TDM 侧没数据了"值得报出来）。 */
    @Test
    void emptyFillMarksExhausted() {
        Queue q = new Queue();
        q.fill(List.of(), "L");
        assertTrue(q.exhausted());
        assertTrue(q.isEmpty());
    }

    /** Token 走 Bearer（场景的 token 支持 ${ENV_VAR} 展开）。 */
    @Test
    void tokenIsSentAsBearer() throws Exception {
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        List<String> auths = new ArrayList<>();
        s.createContext("/api/health", ex -> {
            auths.add(String.valueOf(ex.getRequestHeaders().getFirst("Authorization")));
            respond(ex, 200, "{}");
        });
        s.start();
        try {
            new Client("http://127.0.0.1:" + s.getAddress().getPort(),
                    "s", "tok-123", 3000).ping();
            assertEquals(List.of("Bearer tok-123"), auths);
        } finally {
            s.stop(0);
        }
    }

    /** endpoint 结尾多一个斜杠也要能用（路径拼错的表现是 404 而不是超时）。 */
    @Test
    void trailingSlashEndpointWorks() throws Exception {
        String url = startServer();
        Client c = new Client(url + "/", "s", "", 3000);
        c.ping();
        assertEquals(1, healthCalls.get());
    }

    /** 超时设置真的传下去（不设的话坏 TDM 会把压测挂住）。 */
    @Test
    void timeoutIsApplied() {
        Client c = new Client("http://127.0.0.1:1", "s", "", 200);
        long t0 = System.nanoTime();
        assertThrows(IOException.class, () -> c.acquire("x", 1, 0));
        double ms = (System.nanoTime() - t0) / 1e6;
        assertTrue(ms < 5000, "超时应生效，实耗 " + ms + "ms");
    }
}
