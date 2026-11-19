package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.ApiIntegrationBase;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **项目的测试目的字典**（S-100，`GET/POST/PUT/DELETE .../test-purposes`）。
 *
 * <p>钉住的：① 空项目**幂等种默认清单**；② 增改删闭环；③ 重名回 1005、空名回 1001、不存在回 1004；
 * ④ 字典是**项目维度**——A 项目建的策略，B 项目看不到（各项目一套、各由默认种子初始化）。</p>
 *
 * @author aspinacher
 * @since 2026-10-27
 */
class PerfTestPurposeTests extends ApiIntegrationBase {

    private static final String P = "/api/v1/projects/pay/performance";

    @BeforeAll
    static void startServer() throws Exception {
        boot();
    }

    @AfterAll
    static void stopServer() throws Exception {
        shutdown();
    }

    @Test
    void freshProjectSeedsDefaultStrategies() throws Exception {
        // 用一个**全新项目**断言种子——否则同类的其它用例可能已在 pay 建过策略，
        // 使 pay 字典非空、种子不再触发（种子是「空才种」的幂等语义）。
        String slug = "seed-" + System.nanoTime();
        assertOk("POST", "/api/v1/projects",
                map("name", "种子项目", "slug", slug, "systemCode", "it-sys", "visibility", "PUBLIC"));
        List<Map<String, Object>> rows = dataList(
                send("GET", "/api/v1/projects/" + slug + "/performance/test-purposes", null));
        assertTrue(rows.size() >= 6, "全新项目应种入默认测试目的清单：" + rows);
        assertTrue(rows.stream().anyMatch((row) -> "基准测试".equals(row.get("name"))),
                "默认清单应含「基准测试」：" + rows);
    }

    @Test
    void createListUpdateDeleteRoundTrip() throws Exception {
        String name = "策略-" + System.nanoTime();
        long id = create("POST", P + "/test-purposes", map("name", name, "description", "备注"));
        assertTrue(id > 0, "新建应回 id");

        assertTrue(names().contains(name), "新建后列表应含它：" + names());

        String renamed = name + "-改名";
        assertOk("PUT", P + "/test-purposes/" + id, map("name", renamed));
        assertTrue(names().contains(renamed), "改名后列表应含新名：" + names());
        assertTrue(!names().contains(name), "改名后旧名应消失：" + names());

        assertOk("DELETE", P + "/test-purposes/" + id, null);
        assertTrue(!names().contains(renamed), "删除后列表应不含它：" + names());
    }

    @Test
    void duplicateNameRejected() throws Exception {
        String name = "策略-" + System.nanoTime();
        assertOk("POST", P + "/test-purposes", map("name", name));
        Map<String, Object> payload = json(send("POST", P + "/test-purposes", map("name", name)));
        // 1001/1007 都可能？不——同名必须回 1005（与 perf_pool 等一致）
        assertEquals(Integer.valueOf(1005), ((Number) payload.get("code")).intValue(),
                "同名测试目的应回 1005：" + payload);
    }

    @Test
    void blankNameRejected() throws Exception {
        Map<String, Object> payload = json(send("POST", P + "/test-purposes", map("name", "   ")));
        assertEquals(Integer.valueOf(1001), ((Number) payload.get("code")).intValue(),
                "空名应回 1001：" + payload);
    }

    @Test
    void unknownIdReturnsNotFound() throws Exception {
        Map<String, Object> payload = json(send("PUT", P + "/test-purposes/999999", map("name", "x")));
        assertEquals(Integer.valueOf(1004), ((Number) payload.get("code")).intValue(),
                "不存在的测试目的应回 1004：" + payload);
    }

    @Test
    void dictionaryIsPerProject() throws Exception {
        // 在 pay 建一条独有的策略
        String payOnly = "pay 独有-" + System.nanoTime();
        assertOk("POST", P + "/test-purposes", map("name", payOnly));

        // 另建一个项目 pay2：它应各由默认种子初始化，**看不到** pay 的独有策略
        assertOk("POST", "/api/v1/projects",
                map("name", "支付二", "slug", "pay2", "systemCode", "it-sys", "visibility", "PUBLIC"));
        List<Map<String, Object>> pay2 = dataList(
                send("GET", "/api/v1/projects/pay2/performance/test-purposes", null));
        assertTrue(pay2.stream().noneMatch((row) -> payOnly.equals(row.get("name"))),
                "pay2 不该看到 pay 的测试目的：" + pay2);
        assertTrue(pay2.stream().anyMatch((row) -> "基准测试".equals(row.get("name"))),
                "pay2 应各由默认种子初始化：" + pay2);
    }

    private List<String> names() throws Exception {
        return dataList(send("GET", P + "/test-purposes", null)).stream()
                .map((row) -> String.valueOf(row.get("name")))
                .toList();
    }
}
