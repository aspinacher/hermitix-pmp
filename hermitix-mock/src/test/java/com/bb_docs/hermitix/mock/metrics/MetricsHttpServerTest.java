package com.bb_docs.hermitix.mock.server.metrics;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 监控端点（真实端口）：{@code /metrics} 出 Prometheus 文本、{@code /status} 出 JSON、其它 404。
 */
class MetricsHttpServerTest {

    private static final int PORT = 19391;
    private static final HttpClient CLIENT = HttpClient.newHttpClient();

    private static HttpResponse<String> get(String path) throws Exception {
        return CLIENT.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + PORT + path)).GET().build(),
            HttpResponse.BodyHandlers.ofString());
    }

    @Test
    @DisplayName("/metrics 出文本指标、/status 出 JSON、未知路径 404")
    void servesMetricsAndStatus() throws Exception {
        Metrics m = new Metrics("httpServer", "stub-a", "0.0.1");
        long t0 = m.begin();
        m.end(t0, "g1", "t1", false);

        MetricsHttpServer server = new MetricsHttpServer(PORT, m);
        server.start();
        try {
            HttpResponse<String> metrics = get("/metrics");
            assertEquals(200, metrics.statusCode());
            assertEquals("text/plain; version=0.0.4; charset=utf-8",
                metrics.headers().firstValue("content-type").orElse(""));
            assertTrue(metrics.body().contains(
                "hermitix_requests_total{mode=\"httpServer\",instance=\"stub-a\",group=\"g1\",transaction=\"t1\",outcome=\"success\"} 1"),
                metrics.body());
            assertTrue(metrics.body().contains("hermitix_info{" ), metrics.body());

            HttpResponse<String> status = get("/status");
            assertEquals(200, status.statusCode());
            assertTrue(status.body().contains("\"mode\":\"httpServer\""), status.body());
            assertTrue(status.body().contains("\"instance\":\"stub-a\""), status.body());
            assertTrue(status.body().contains("\"reqCount\":1"), status.body());

            assertEquals(404, get("/nope").statusCode());
            assertEquals(404, get("/metrics/").statusCode(), "未命中路径应 404");
        } finally {
            server.stop();
        }
    }

    @Test
    @DisplayName("端口被占：start 抛异常且自清理线程组；重复 stop 不炸")
    void bindFailureCleansUpAndRepeatStopIsSafe() throws Exception {
        // 先占住端口
        MetricsHttpServer squatter = new MetricsHttpServer(PORT, new Metrics("httpServer", "x", "v"));
        squatter.start();

        int threadsBefore = Thread.activeCount();
        MetricsHttpServer doomed = new MetricsHttpServer(PORT, new Metrics("httpServer", "y", "v"));
        // 应抛出（绑定失败）……
        assertThrows(Exception.class, doomed::start, "端口被占时 start 应抛绑定异常");
        // ……且失败路径已自清理：等关闭宽限期后线程数应回落（不因 bind 失败留泄漏线程）
        for (int i = 0; i < 20 && Thread.activeCount() > threadsBefore; i++) {
            Thread.sleep(100);
        }
        assertTrue(Thread.activeCount() <= threadsBefore,
            "bind 失败后监控线程组应已关闭，实际活跃线程数未回落: " + Thread.activeCount() + " > " + threadsBefore);
        // 失败后重复 stop 也不应抛
        assertDoesNotThrow(doomed::stop);

        squatter.stop();
    }
}
