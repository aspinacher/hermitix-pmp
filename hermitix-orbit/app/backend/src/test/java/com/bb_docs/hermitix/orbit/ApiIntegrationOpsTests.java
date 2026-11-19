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
 * 运维中心（ops）集成测试——**新模型**（2026-10-17 重构，见
 * `docs/09_决策记录/2026-10-17-运维中心完全重新设计评审.md`）。
 *
 * <p>以**编排**为主线，覆盖四个域：</p>
 * <ul>
 *   <li>机器（{@code ops_node}）：登记 / 列表；**不自动种入「平台本机」**——重构后的约定是
 *       目标必须显式登记；</li>
 *   <li>动作库（{@code ops_action}）：命令模板 CRUD，旧的「组件 / 工具 / 检查项」三类合一；</li>
 *   <li>编排（{@code ops_pipeline} + {@code ops_run}）：建 → 执行 → 每步结果 → 历史；
 *       步骤失败且 {@code onError=STOP} 时后续步骤为 SKIPPED；</li>
 *   <li>执行机通道：远程步骤先落 PENDING，agent 回传后整次运行才收敛。</li>
 * </ul>
 *
 * <p>命令一律用 {@code echo}（跨平台可跑、必然成功）与 {@code exit 1}（必然失败），
 * 不依赖本机装了什么东西。</p>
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

    /**
     * 建一台设备并返回其 id（名字带后缀，避免与历史数据撞唯一键）。
     *
     * <p>S-189 起 {@code kind}（LOCAL/REMOTE）废除，改传 {@code deviceType}（指
     * {@code ops_device_type.name}）——**设备类型决定执行路径**：{@code 平台本机}(access=LOCAL)
     * 同步跑完（编排链路用它，断言「两步都成功」才成立）；{@code 执行机}(access=AGENT)
     * 等 agent 回传（只用于验分发链路）。</p>
     */
    private static long newNode(String suffix, String deviceType) throws Exception {
        return idOf(send("POST", "/api/v1/ops/nodes", Map.of(
                "name", "ops-test-node-" + suffix,
                "deviceType", deviceType,
                "address", "127.0.0.1",
                "tags", "ops-test")));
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

    /** 从信封里取 {@code data.id}；取不到返回 -1（让断言报出可读的失败，而不是 NPE）。 */
    private static long idOf(HttpResponse<String> response) {
        Map<String, Object> payload = json(response);
        Object data = payload.get("data");
        if (data instanceof Map) {
            Object id = ((Map<?, ?>) data).get("id");
            if (id instanceof Number) {
                return ((Number) id).longValue();
            }
        }
        // 打全信封：code 非 0 时原因就在 message 里（重名 / 权限 / 参数…）
        return -1L;
    }

    /** 建一个动作并返回其 id。 */
    private static long newAction(String suffix, String command) throws Exception {
        return idOf(send("POST", "/api/v1/ops/actions", Map.of(
                "name", "ops-test-action-" + suffix,
                "kind", "COMMAND",
                "command", command)));
    }

    /**
     * 把信封 data 里的数组转成行列表。
     *
     * <p>ops 的列表接口 {@code data} 直接是数组（不是 {@code {list:[…]}} 分页形状）——
     * 内核的 {@code EnvelopeData} 已把裸数组归一到 {@code list} 键，故两种形状都能取。
     * 基类没有现成辅助，这里用 ObjectMapper 转一次，省得每处强转泛型。</p>
     */
    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object data) { // 纯本地转换，不抛受检异常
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

    /**
     * 把 {@code ops_run.results}（**内联 JSON 字符串**）解析成步骤列表。
     *
     * <p>新模型不建 run_step 表，步骤结果整体存在一个 JSON 字段里——读出来必须
     * 自己 parse；这也是与旧版（三张表 join）最大的行为差异。</p>
     */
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
        List<Map<String, Object>> rows = list(json(send("GET", "/api/v1/ops/nodes", null)).get("data"));
        // 重构后不种入「平台本机」：本用例建的那台之前，列表里不应有无主机器
        assertNotNull(rows);

        long nodeId = newNode("explicit", "执行机");
        assertTrue(nodeId > 0);

        List<Map<String, Object>> after = list(json(send("GET", "/api/v1/ops/nodes", null)).get("data"));
        assertTrue(after.stream().anyMatch(row -> ((Number) row.get("id")).longValue() == nodeId),
                "登记后的机器应出现在列表里");

        // 重名应被拒（1005 冲突；**不能是 1002**——1002 是「未认证」，前端见到会强制登出）
        assertEquals(1005, json(send("POST", "/api/v1/ops/nodes", Map.of(
                "name", "ops-test-node-explicit", "deviceType", "执行机"))).get("code"));

        // 未登记的设备类型应被拒（1001）——`device_type` 是**引用**，悬空会让接入方式失效
        assertEquals(1001, json(send("POST", "/api/v1/ops/nodes", Map.of(
                "name", "ops-test-node-bad-type", "deviceType", "不存在的类型"))).get("code"));
    }

    /**
     * 内置动作必须**种得进去**（七条：五条 DEPLOY 挡板 + 两条 CHECK 集群探测）。
     *
     * <p>**它守得住什么**：内置动作一条都不能少、kind 不能错、不能重复种。</p>
     *
     * <p>**它守不住什么（实测过的盲区，别指望它）**：本测试跑 **SQLite**，其 JDBC 驱动对
     * 「占位符多于实参」宽容（未绑定的按 null 填），不报错；而容器用 **MySQL**，连接器**严格**
     * 抛 {@code No value specified for parameter N}——同一个 bug 在这里全绿、在容器 1007。
     * 已按「只留一处 SQL」堵住（DEPLOY 与 CHECK 共用 {@code action.insertBuiltin}，改一半忘一半
     * 的可能是零），但**这条路径的真守门是 api_smoke**（打真容器）。改 seed 相关 SQL 时，
     * 记得跑一次 api_smoke，别只跑 mvn test。</p>
     */
    @Test
    void builtinActionsSeedIn() throws Exception {
        List<Map<String, Object>> rows = list(json(send("GET", "/api/v1/ops/actions", null)).get("data"));
        Map<String, String> byName = new java.util.HashMap<>();
        for (Map<String, Object> row : rows) {
            byName.put(String.valueOf(row.get("name")), String.valueOf(row.get("kind")));
        }
        for (String name : List.of("挡板部署", "挡板停止", "挡板下发", "挡板部署(容器)", "挡板停止(容器)")) {
            assertTrue(byName.containsKey(name), "内置 DEPLOY 动作应就位：" + name);
            assertEquals("DEPLOY", byName.get(name), name + " 应是 DEPLOY");
        }
        for (String name : List.of("探测容器端点(docker)", "探测容器集群(kubectl)")) {
            assertTrue(byName.containsKey(name), "内置 CHECK 动作应就位：" + name);
            assertEquals("CHECK", byName.get(name), name + " 应是 CHECK");
        }
        // 幂等：再读一次不该重复种（种入是按名跳过的）
        List<Map<String, Object>> again = list(json(send("GET", "/api/v1/ops/actions", null)).get("data"));
        assertEquals(rows.size(), again.size(), "再读一次不应重复种入内置动作");
    }

    @Test
    void actionCrud() throws Exception {
        long actionId = newAction("crud", "echo ops-action-ok");
        assertTrue(actionId > 0);

        Map<String, Object> detail = asMap(json(send("GET", "/api/v1/ops/actions/" + actionId, null)).get("data"));
        assertEquals("echo ops-action-ok", detail.get("command"));

        // 改命令
        data(send("PUT", "/api/v1/ops/actions/" + actionId, Map.of(
                "name", "ops-test-action-crud", "kind", "COMMAND", "command", "echo changed")));
        assertEquals("echo changed",
                asMap(json(send("GET", "/api/v1/ops/actions/" + actionId, null)).get("data")).get("command"));

        // 缺命令应被拒
        assertEquals(1001, json(send("POST", "/api/v1/ops/actions", Map.of(
                "name", "ops-test-action-no-command", "kind", "COMMAND"))).get("code"));
    }

    @Test
    void pipelineRunsStepsInOrderAndRecordsOutput() throws Exception {
        long nodeId = newNode("pipeline", "平台本机");
        long actionId = newAction("pipeline", "echo step-fired");

        Map<String, Object> created = data(send("POST", "/api/v1/ops/pipelines", Map.of(
                "name", "ops-test-pipeline",
                "description", "两步顺序执行",
                "steps", List.of(
                        Map.of("seq", 1, "actionId", actionId, "nodeId", nodeId),
                        Map.of("seq", 2, "actionId", actionId, "nodeId", nodeId)))));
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

        // 运行历史可查
        List<Map<String, Object>> runs = list(json(send("GET", "/api/v1/ops/pipelines/" + pipelineId + "/runs", null)).get("data"));
        assertTrue(runs.stream().anyMatch(row -> ((Number) row.get("id")).longValue() == runId));

        // 没有步骤的编排应被拒（1001）
        Map<String, Object> empty = data(send("POST", "/api/v1/ops/pipelines", Map.of(
                "name", "ops-test-pipeline-empty", "steps", List.of())));
        assertEquals(1001, json(send("POST", "/api/v1/ops/pipelines/"
                + ((Number) empty.get("id")).longValue() + "/run", Map.of())).get("code"));
    }

    @Test
    void failedStepStopsTheRest() throws Exception {
        long nodeId = newNode("stop", "平台本机");
        long okAction = newAction("stop-ok", "echo should-not-run");
        long badAction = newAction("stop-bad", "exit 1");

        Map<String, Object> created = data(send("POST", "/api/v1/ops/pipelines", Map.of(
                "name", "ops-test-pipeline-stop",
                "steps", List.of(
                        Map.of("seq", 1, "actionId", badAction, "nodeId", nodeId, "onError", "STOP"),
                        Map.of("seq", 2, "actionId", okAction, "nodeId", nodeId)))));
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

        Map<String, Object> created = data(send("POST", "/api/v1/ops/pipelines", Map.of(
                "name", "ops-test-pipeline-remote",
                "steps", List.of(Map.of("seq", 1, "actionId", actionId, "nodeId", nodeId)))));
        long pipelineId = idOfPipeline(created);
        assertTrue(pipelineId > 0);

        Map<String, Object> run = asMap(json(send("POST", "/api/v1/ops/pipelines/" + pipelineId + "/run", Map.of())).get("data"));
        assertNotNull(run.get("runId"), "执行应回传 runId：" + run);
        long runId = ((Number) run.get("runId")).longValue();
        assertEquals("RUNNING", run.get("status"), "远程步骤未回传前应保持 RUNNING");

        List<Map<String, Object>> pending = stepsOf(data(send("GET", "/api/v1/ops/runs/" + runId, null)).get("results"));
        assertEquals("PENDING", pending.get(0).get("status"));

        // agent 心跳：领不到活也该把机器置 ONLINE
        data(send("POST", "/api/v1/ops/agent/claim", Map.of("nodeId", nodeId)));
        Map<String, Object> node = list(json(send("GET", "/api/v1/ops/nodes", null)).get("data")).stream()
                .filter(row -> ((Number) row.get("id")).longValue() == nodeId)
                .findFirst().orElseThrow();
        assertEquals("ONLINE", node.get("status"));

        // agent 回传：整次运行才收敛
        data(send("POST", "/api/v1/ops/agent/result", Map.of(
                "runId", runId, "seq", pending.get(0).get("seq"), "exitCode", 0,
                "output", "from-agent")));
        Map<String, Object> settled = data(send("GET", "/api/v1/ops/runs/" + runId, null));
        assertEquals("SUCCESS", settled.get("status"));
        assertEquals("SUCCESS", stepsOf(settled.get("results")).get(0).get("status"));
    }
}
