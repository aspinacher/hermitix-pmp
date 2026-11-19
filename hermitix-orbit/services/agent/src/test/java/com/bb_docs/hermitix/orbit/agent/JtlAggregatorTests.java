package com.bb_docs.hermitix.orbit.agent;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * JTL 聚合的**纯逻辑**单测：概览指标 + **时间序列**（趋势图数据：TPS / 响应时间 / 活跃线程）。
 * 不碰网络与 JMeter——只喂一段 CSV 文本、断言解析结果。
 */
class JtlAggregatorTests {

    @Test
    void 时间序列按桶产出tps响应时间与活跃线程() throws Exception {
        Path jtl = Files.createTempFile("jtl-series", ".jtl");
        // 2 秒、每秒 2 个样本、RT=100ms、allThreads=3
        StringBuilder csv = new StringBuilder("timeStamp,elapsed,label,responseCode,success,failureMessage,allThreads\n");
        long base = 1_700_000_000_000L;
        for (int sec = 0; sec < 2; sec++) {
            for (int i = 0; i < 2; i++) {
                long ts = base + sec * 1000L + i * 100L;
                csv.append(ts).append(",100,登录,200,true,,3\n");
            }
        }
        Files.writeString(jtl, csv.toString());

        JMeterRunner.Result result = JtlAggregator.aggregate(jtl);

        assertEquals(4, ((Number) result.metrics.get("totalSamples")).intValue());
        assertFalse(result.series.isEmpty(), "应产出时间序列");
        assertEquals(1000, result.bucketMs);

        Map<String, Object> first = result.series.get(0);
        assertEquals(0, ((Number) first.get("t")).intValue());
        assertEquals(2.0, ((Number) first.get("tps")).doubleValue(), 0.001, "每秒 2 个样本");
        assertEquals(100.0, ((Number) first.get("rt")).doubleValue(), 0.001);
        assertEquals(3, ((Number) first.get("users")).intValue(), "活跃线程取 allThreads");
    }
}
