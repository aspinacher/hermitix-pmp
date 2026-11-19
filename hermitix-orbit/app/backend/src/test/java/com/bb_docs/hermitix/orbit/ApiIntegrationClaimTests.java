package com.bb_docs.hermitix.orbit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 执行机**领取任务**时下发的**完整材料**：线程组压力、域名绑定、日志级别、结果输出（含口令外置）、
 * 引擎版本、启用文件清单——覆盖 {@code ExecutionClaim} 的载荷组装。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
class ApiIntegrationClaimTests extends ApiIntegrationBase {

    @BeforeAll
    static void startServer() throws Exception {
        boot();
    }

    @AfterAll
    static void stopServer() throws Exception {
        shutdown();
    }

    @Test
    @SuppressWarnings("unchecked")
    void claimCarriesFullMaterials() throws Exception {
        long node = create("POST", "/api/v1/nodes", map("name", "载荷节点", "concurrency", 2));
        assertOk("POST", "/api/v1/nodes/" + node + "/online", map());
        long scenario = create("POST", F + "/scenarios", map("name", "载荷场景"));

        // 线程组压力（claim 里的 groups）
        assertOk("PUT", F + "/scenarios/" + scenario + "/group-pressures", map("items", List.of(
                map("groupName", "组1", "users", 5, "mode", "DURATION", "durationSec", 30, "onError", "CONTINUE"))));
        // 高级配置：域名绑定 + 日志级别 + 结果输出（口令外置 env:）+ 引擎版本
        assertOk("PUT", F + "/scenarios/" + scenario + "/advanced", map(
                "settings", map("logLevel", "DEBUG"),
                "domains", List.of(map("domain", "api.example.com", "ip", "1.2.3.4")),
                "csvDataSets", List.of(), "variables", map("ENV", List.of(), "JMETER", List.of(), "SYSTEM", List.of()),
                "resultSink", map("enabled", true, "sinkType", "INFLUXDB", "endpoint", "http://influx:8086",
                        "target", "perf", "secretEnv", "PERF_SINK_SECRET"),
                "engine", map("jmeter", "apache-jmeter-5.6", "jdk", "jdk-17")));
        // 一个启用文件（claim 里的 files）
        sendMultipart(F + "/scenarios/" + scenario + "/files", "s.jmx",
                "<jmeterTestPlan/>".getBytes(StandardCharsets.UTF_8), map("kind", "JMX"));

        assertOk("POST", F + "/scenarios/" + scenario + "/start", map("parallel", true));
        Map<String, Object> claimed = data(send("POST", "/api/v1/executions/claim", map("nodeId", node)));
        assertEquals(Boolean.TRUE, claimed.get("claimed"), String.valueOf(claimed));

        assertTrue(claimed.get("groups") instanceof List, "应带线程组压力字段（无脚本时为空的快照）");
        assertTrue(((List<?>) claimed.get("dns")).size() >= 1, "应下发域名绑定");
        assertEquals("DEBUG", claimed.get("logLevel"));
        assertTrue(claimed.get("resultSink") instanceof Map, "应下发结果输出：" + claimed.get("resultSink"));
        assertTrue(claimed.get("engine") instanceof Map, "应下发引擎版本：" + claimed.get("engine"));
        assertTrue(((List<?>) claimed.get("files")).size() >= 1, "应下发文件清单");

        assertOk("DELETE", F + "/scenarios/" + scenario, null);
    }
}
