package com.bb_docs.hermitix.orbit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 执行机资源池的**作用域**（S-215 池合并后）：池统一走 ops 单源 `/api/v1/ops/pools`，
 * scope 三档 PLATFORM / PROJECT / TYPE；项目消费方视图（`?projectId=`）回「平台 ∪ 自己可用」，
 * 项目场景可绑定平台级池并领取。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
class ApiIntegrationPoolScopeTests extends ApiIntegrationBase {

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
    void globalPoolUsableByProjectScenario() throws Exception {
        long node = create("POST", "/api/v1/nodes", map("name", "全局池节点", "concurrency", 2));
        assertOk("POST", "/api/v1/nodes/" + node + "/online", map());

        // 平台级建池（管理员）——S-245：池合并（S-215/P5b）后池走 ops 单源，
        // 平台级 = scope=PLATFORM（默认档），PERF 域成员是执行机
        long pool = create("POST", "/api/v1/ops/pools", map("name", "全局共享池",
                "domains", List.of("PERF"), "mode", "DIRECT", "strategy", "LEAST_BUSY",
                "nodeIds", List.of(node)));

        // 列表含它且 scope=PLATFORM
        List<Map<String, Object>> all = (List<Map<String, Object>>) json(send("GET", "/api/v1/ops/pools", null))
                .get("data");
        Map<String, Object> found = all.stream()
                .filter(row -> "全局共享池".equals(row.get("name"))).findFirst().orElse(null);
        assertTrue(found != null && "PLATFORM".equals(found.get("scope")), "平台池应带 scope=PLATFORM：" + all);

        // 项目消费方视图（?projectId=）含平台池——池合并后「平台 ∪ 自己可用」的口径（S-98 §2.1）
        long payId = ((Number) data(send("GET", "/api/v1/projects/pay", null)).get("id")).longValue();
        List<Map<String, Object>> forProject = (List<Map<String, Object>>) json(
                send("GET", "/api/v1/ops/pools?projectId=" + payId, null)).get("data");
        assertTrue(forProject.stream().anyMatch(row -> "全局共享池".equals(row.get("name"))),
                "项目视图应含平台级池（平台 ∪ 自己可用）：" + forProject);

        // 项目场景可绑定平台池 → 触发执行 → 池内节点领取
        long scenario = create("POST", F + "/scenarios", map("name", "全局池场景"));
        assertOk("PUT", F + "/scenarios/" + scenario + "/run-config", map("mode", "SINGLE", "poolId", pool));
        assertEquals(1004, json(send("PUT", F + "/scenarios/" + scenario + "/run-config",
                map("mode", "SINGLE", "poolId", 999999))).get("code"));
        assertOk("PUT", F + "/scenarios/" + scenario + "/run-config", map("mode", "SINGLE", "poolId", pool));
        assertOk("POST", F + "/scenarios/" + scenario + "/start", map("parallel", true));
        Map<String, Object> claimed = data(send("POST", "/api/v1/executions/claim", map("nodeId", node)));
        assertTrue(Boolean.TRUE.equals(claimed.get("claimed")), "平台池成员应能领取任务：" + claimed);

        // 清理：先解引用（run-config 置空），再删池（「在用」反查挂钩 pool_ref 行，S-234 P6）
        assertOk("PUT", F + "/scenarios/" + scenario + "/run-config", map("poolId", null));
        assertOk("DELETE", F + "/scenarios/" + scenario, null);
        assertOk("DELETE", "/api/v1/ops/pools/" + pool, null);
    }
}
