package com.bb_docs.hermitix.orbit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 运维中心（ops）集成测试——S-309 R5 资源模型语义。
 *
 * <p>CRUD 全走统一资源 API {@code /ops/resources/{plural}}（spec/labels JSON 串）；
 * 运行时面保留：{@code POST /ops/pipelines/{id}/run}（执行入口）、
 * {@code GET /ops/runs/{runId}}（运行明细）、agent claim/result（PULL 协议）。</p>
 *
 * <p>命令一律用 {@code echo}（跨平台可跑、必然成功）与 {@code exit 1}（必然失败）。</p>
 *
 * @author aspinacher
 * @since 2026-10-17
 */
class ApiIntegrationOpsTests extends ApiIntegrationBase {

    @BeforeAll
    static void startServer() throws Exception {
        boot();
    }

    @AfterAll
    static void stopServer() throws Exception {
        shutdown();
    }

    /** 建一台机器资源并返回其 id（本机带 localExec 同步执行；全 ONLINE）。 */
    private static long newNode(String suffix, String deviceType) throws Exception {
        return idOf(send("POST", "/api/v1/ops/resources/machines", Map.of(
                "name", "ops-test-node-" + suffix,
                "spec", Map.of("deviceType", deviceType, "address", "127.0.0.1",
                        "tags", "ops-test", "status", "ONLINE",
                        "localExec", "平台本机".equals(deviceType)))));
    }

    /** 把可能是 null / 非 Map 的值安全转成 Map（取不到字段时给空 map 而非 NPE）。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : Map.of();
    }

    /** 取编排 id；取不到返回 -1。 */
    private static long idOfPipeline(Map<String, Object> created) {
        Object id = created == null ? null : created.get("id");
        return id instanceof Number ? ((Number) id).longValue() : -1L;
    }

    /** 从信封里取 data.id；取不到返回 -1（让断言报出可读的失败，而不是 NPE）。 */
    private static long idOf(HttpResponse<String> response) {
        Map<String, Object> payload = json(response);
        Object data = payload.get("data");
        if (data instanceof Map) {
            Object id = ((Map<?, ?>) data).get("id");
            if (id instanceof Number) {
                return ((Number) id).longValue();
            }
        }
        return -1L;
    }

    /** 建一个动作资源并返回其 id。 */
    private static long newAction(String suffix, String command) throws Exception {
        return idOf(send("POST", "/api/v1/ops/resources/actiontemplates", Map.of(
                "name", "ops-test-action-" + suffix,
                "spec", Map.of("kind", "COMMAND", "command", command, "interpreter", "SHELL"))));
    }

    /** 建一条编排资源（steps 进 spec）；返回 data。 */
    private static Map<String, Object> newPipeline(String name, String description, List<Map<String, Object>> steps) throws Exception {
        return data(send("POST", "/api/v1/ops/resources/pipelines", Map.of(
                "name", name,
                "spec", Map.of("description", description, "steps", steps))));
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object data) {
        if (data instanceof List) {
            return (List<Map<String, Object>>) data;
        }
        if (data instanceof Map) {
            Object inner = ((Map<String, Object>) data).get("list");
            if (inner instanceof List) {
                return (List<Map<String, Object>>) inner;
            }
        }
        return List.of();
    }

    /** 把运行 results（内联 JSON 字符串或数组）解析成步骤列表。 */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> stepsOf(Object raw) {
        if (raw instanceof List) {
            return (List<Map<String, Object>>) raw;
        }
        if (raw instanceof String) {
            try {
                return JSON.convertValue(JSON.readTree((String) raw), List.class);
            } catch (Exception parseError) {
                return List.of();
            }
        }
        return List.of();
    }

    @Test
    void nodesRequireExplicitRegistration() throws Exception {
        List<Map<String, Object>> rows = list(json(send("GET", "/api/v1/ops/resources/machines", null)).get("data"));
        assertNotNull(rows);

        long nodeId = newNode("explicit", "执行机");
        assertTrue(nodeId > 0);

        List<Map<String, Object>> after = list(json(send("GET", "/api/v1/ops/resources/machines", null)).get("data"));
        assertTrue(after.stream().anyMatch(row -> ((Number) row.get("id")).longValue() == nodeId),
                "登记后的机器应出现在列表里");

        // 重名应被拒（资源 API 语义：1001 已存在）
        assertEquals(1001, json(send("POST", "/api/v1/ops/resources/machines", Map.of(
                "name", "ops-test-node-explicit", "spec", Map.of("address", "127.0.0.1")))).get("code"));
    }

    /**
     * 内置动作必须种得进去（五条 DEPLOY 挡板 + 两条 CHECK 探测）——种入副作用
     * 已迁到 GET /ops/resources/actiontemplates（OpsResourceHandler 幂等补齐）。
     */
    @Test
    void builtinActionsSeedIn() throws Exception {
        List<Map<String, Object>> rows = list(json(send("GET", "/api/v1/ops/resources/actiontemplates", null)).get("data"));
        Map<String, String> byName = new java.util.HashMap<>();
        for (Map<String, Object> row : rows) {
            byName.put(String.valueOf(row.get("name")), specKind(row));
        }
        for (String name : List.of("挡板部署", "挡板停止", "挡板下发", "挡板部署(容器)", "挡板停止(容器)")) {
            assertTrue(byName.containsKey(name), "内置 DEPLOY 动作应就位：" + name);
            assertEquals("DEPLOY", byName.get(name), name + " 应是 DEPLOY");
        }
        for (String name : List.of("探测容器端点(docker)", "探测容器集群(kubectl)")) {
            assertTrue(byName.containsKey(name), "内置 CHECK 动作应就位：" + name);
            assertEquals("CHECK", byName.get(name), name + " 应是 CHECK");
        }
        List<Map<String, Object>> again = list(json(send("GET", "/api/v1/ops/resources/actiontemplates", null)).get("data"));
        assertEquals(rows.size(), again.size(), "再读一次不应重复种入内置动作");
    }

    /** 从资源行 spec JSON 串里取 kind。 */
    private static String specKind(Map<String, Object> row) {
        Object spec = row.get("spec");
        if (spec instanceof String text && text.contains("\"kind\":\"DEPLOY\"")) {
            return "DEPLOY";
        }
        if (spec instanceof String text && text.contains("\"kind\":\"CHECK\"")) {
            return "CHECK";
        }
        return "";
    }

    @Test
    void actionCrud() throws Exception {
        long actionId = newAction("crud", "echo ops-action-ok");
        assertTrue(actionId > 0);

        Map<String, Object> detail = asMap(json(send("GET", "/api/v1/ops/resources/actiontemplates/ops-test-action-crud", null)).get("data"));
        assertTrue(String.valueOf(detail.get("spec")).contains("echo ops-action-ok"), "spec 应含命令：" + detail.get("spec"));

        // 改命令（PATCH 覆盖 spec）
        data(send("PATCH", "/api/v1/ops/resources/actiontemplates/ops-test-action-crud", Map.of(
                "spec", Map.of("kind", "COMMAND", "command", "echo changed", "interpreter", "SHELL"))));
        assertTrue(String.valueOf(asMap(json(send("GET", "/api/v1/ops/resources/actiontemplates/ops-test-action-crud", null)).get("data"))
                .get("spec")).contains("echo changed"), "改后 spec 应含新命令");
    }

    @Test
    void pipelineRunsStepsInOrderAndRecordsOutput() throws Exception {
        long nodeId = newNode("pipeline", "平台本机");
        long actionId = newAction("pipeline", "echo step-fired");

        Map<String, Object> created = newPipeline("ops-test-pipeline", "两步顺序执行", List.of(
                Map.of("seq", 1, "actionId", actionId, "nodeId", nodeId),
                Map.of("seq", 2, "actionId", actionId, "nodeId", nodeId)));
        long pipelineId = idOfPipeline(created);
        assertTrue(pipelineId > 0);

        Map<String, Object> run = asMap(json(send("POST", "/api/v1/ops/pipelines/" + pipelineId + "/run", Map.of())).get("data"));
        assertNotNull(run.get("runId"), "执行应回传 runId：" + run);
        long runId = ((Number) run.get("runId")).longValue();
        assertEquals("SUCCESS", run.get("status"));

        Map<String, Object> detail = asMap(json(send("GET", "/api/v1/ops/runs/" + runId, null)).get("data"));
        List<Map<String, Object>> steps = stepsOf(detail.get("results"));
        assertEquals(2, steps.size());
        assertTrue(steps.stream().allMatch(step -> "SUCCESS".equals(step.get("status"))),
                "两步都应成功：" + steps);
        assertTrue(String.valueOf(steps.get(0).get("output")).contains("step-fired"),
                "输出应记下命令结果");

        // 运行历史：Run 资源按 spec.pipelineId 过滤
        List<Map<String, Object>> runs = list(json(send("GET", "/api/v1/ops/resources/runs", null)).get("data"));
        assertTrue(runs.stream().anyMatch(row -> ((Number) row.get("id")).longValue() == runId));

        // 没有步骤的编排应被拒（1001）
        Map<String, Object> empty = newPipeline("ops-test-pipeline-empty", "空", List.of());
        assertEquals(1001, json(send("POST", "/api/v1/ops/pipelines/"
                + ((Number) empty.get("id")).longValue() + "/run", Map.of())).get("code"));
    }

    @Test
    void failedStepStopsTheRest() throws Exception {
        long nodeId = newNode("stop", "平台本机");
        long okAction = newAction("stop-ok", "echo should-not-run");
        long badAction = newAction("stop-bad", "exit 1");

        Map<String, Object> created = newPipeline("ops-test-pipeline-stop", "失败语义", List.of(
                Map.of("seq", 1, "actionId", badAction, "nodeId", nodeId, "onError", "STOP"),
                Map.of("seq", 2, "actionId", okAction, "nodeId", nodeId)));
        long pipelineId = idOfPipeline(created);
        assertTrue(pipelineId > 0);

        Map<String, Object> run = asMap(json(send("POST", "/api/v1/ops/pipelines/" + pipelineId + "/run", Map.of())).get("data"));
        assertEquals("FAILED", run.get("status"));

        List<Map<String, Object>> steps = stepsOf(data(send("GET", "/api/v1/ops/runs/" + ((Number) run.get("runId")).longValue(), null)).get("results"));
        assertEquals("FAILED", steps.get(0).get("status"));
        assertEquals("SKIPPED", steps.get(1).get("status"));
        assertFalse(String.valueOf(steps.get(1).get("output")).contains("should-not-run"),
                "被跳过的步骤不该真的执行：" + steps.get(1));
    }

    @Test
    void remoteStepWaitsForAgentCallback() throws Exception {
        long nodeId = newNode("remote", "执行机");
        long actionId = newAction("remote", "echo from-agent");

        Map<String, Object> created = newPipeline("ops-test-pipeline-remote", "远程", List.of(
                Map.of("seq", 1, "actionId", actionId, "nodeId", nodeId)));
        long pipelineId = idOfPipeline(created);
        assertTrue(pipelineId > 0);

        Map<String, Object> run = asMap(json(send("POST", "/api/v1/ops/pipelines/" + pipelineId + "/run", Map.of())).get("data"));
        assertNotNull(run.get("runId"), "执行应回传 runId：" + run);
        long runId = ((Number) run.get("runId")).longValue();
        assertEquals("RUNNING", run.get("status"), "远程步骤未回传前应保持 RUNNING");

        List<Map<String, Object>> pending = stepsOf(data(send("GET", "/api/v1/ops/runs/" + runId, null)).get("results"));
        assertEquals("PENDING", pending.get(0).get("status"));

        // agent 心跳：领不到活也该把机器置 ONLINE（资源 status {phase:ONLINE}）
        data(send("POST", "/api/v1/ops/agent/claim", Map.of("nodeId", nodeId)));
        Map<String, Object> node = list(json(send("GET", "/api/v1/ops/resources/machines", null)).get("data")).stream()
                .filter(row -> ((Number) row.get("id")).longValue() == nodeId)
                .findFirst().orElseThrow();
        assertTrue(String.valueOf(node.get("status")).contains("ONLINE"), "心跳后资源 status 应含 ONLINE");

        // agent 回传：整次运行才收敛
        data(send("POST", "/api/v1/ops/agent/result", Map.of(
                "runId", runId, "seq", pending.get(0).get("seq"), "exitCode", 0,
                "output", "from-agent")));
        Map<String, Object> settled = data(send("GET", "/api/v1/ops/runs/" + runId, null));
        assertEquals("SUCCESS", settled.get("status"));
        assertEquals("SUCCESS", stepsOf(settled.get("results")).get(0).get("status"));
    }
}
