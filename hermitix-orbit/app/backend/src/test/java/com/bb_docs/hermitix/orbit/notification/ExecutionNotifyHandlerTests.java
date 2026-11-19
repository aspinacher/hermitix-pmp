package com.bb_docs.hermitix.orbit.notification;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 压测完成通知的**成文**（`perf.execution.changed` → 站内消息文案）。
 *
 * <p>文案是最终到人眼里的东西，把「有场景名 / 有指标 / 什么都没有」的组合钉住——指标缺一不可崩。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class ExecutionNotifyHandlerTests {

    @Test
    void doneReadsScenarioStatusAndMetrics() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("scenarioName", "登录压测");
        payload.put("status", "DONE");
        payload.put("errorRate", 0.005);
        payload.put("avgRt", 42.5);
        payload.put("totalSamples", 12000);
        assertEquals("[执行] 场景「登录压测」 DONE · 错误率 0.5% · 平均 RT 42.5ms · 样本 12000",
                ExecutionNotifyHandler.compose(payload));
    }

    @Test
    void integerMetricsDropTheTrailingDotZero() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("scenarioName", "下单压测");
        payload.put("status", "FAILED");
        payload.put("errorRate", 0.08);
        payload.put("avgTps", 400.0);
        assertEquals("[执行] 场景「下单压测」 FAILED · 错误率 8% · 平均 TPS 400",
                ExecutionNotifyHandler.compose(payload));
    }

    @Test
    void barePayloadStillProducesALine() {
        // 裁剪载荷不能崩：null 一律穿过，出一行不给订阅方添乱
        assertEquals("[执行] 压测 完成", ExecutionNotifyHandler.compose(new LinkedHashMap<>()));
    }
}
