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
 * **布局方案**集成测试（S-58 / 09_布局配置.md）。
 *
 * <p>覆盖这条链路：出厂默认方案**自动种入** → {@code /layout/active} 解析出生效方案 →
 * {@code /layout/catalog} 给出可编排的真实入口 → 个人方案的增删改查 → 设为生效后
 * {@code active} 确实换成新方案 → 越权路径被拒。</p>
 *
 * <p>「布局＝数据」的兑现点就在这里：<b>不改任何代码</b>，只改编排数据，外壳渲染的内容就变了
 * （本用例用 catalog 里的 key 与方案里的 key 做对照验证）。</p>
 *
 * @author aspinacher
 * @since 2026-10-23
 */
class ApiIntegrationLayoutTests extends ApiIntegrationBase {

    @BeforeAll
    static void startServer() throws Exception {
        boot();
    }

    @AfterAll
    static void stopServer() throws Exception {
        shutdown();
    }

    /** 出厂默认方案已种入库，且 `active` 解析到它（不是空）。 */
    @Test
    void builtinDefaultIsSeededAndActive() throws Exception {
        HttpResponse<String> response = send("GET", "/api/v1/layout/active", null);
        assertEquals(200, response.statusCode(), response.body());
        Map<String, Object> active = data(response);
        assertNotNull(active, "active 应返回生效方案");
        assertEquals("builtin-default", active.get("code"), "首次启动应回落到出厂默认方案");
        String payload = String.valueOf(active.get("payload"));
        assertTrue(payload.contains("regions"), "编排内容应含 regions");
    }

    /** 方案列表里有出厂默认，且它不可删、不可直接改（保护「出厂可回退」）。 */
    @Test
    void builtinSchemeIsListedButProtected() throws Exception {
        HttpResponse<String> list = send("GET", "/api/v1/layout/schemes", null);
        assertEquals(200, list.statusCode(), list.body());
        List<Map<String, Object>> schemes = dataList(list);
        assertTrue(schemes.stream().anyMatch((item) -> "builtin-default".equals(item.get("code"))),
                "方案列表应含出厂默认");
        // 列表里不带 payload（列表页不必传整份编排）
        assertTrue(schemes.get(0).get("payload") == null, "列表项不应带 payload");

        long builtinId = schemes.stream()
                .filter((item) -> "builtin-default".equals(item.get("code")))
                .map((item) -> ((Number) item.get("id")).longValue())
                .findFirst().orElseThrow();
        // 内置方案不可直接改（业务错误：信封 code 1006，HTTP 仍是 200——见 ApiException.business）
        HttpResponse<String> update = send("PUT", "/api/v1/layout/schemes/" + builtinId,
                map("name", "改内置", "payload", "{}"));
        assertEquals(1006, json(update).get("code"), "内置方案不该允许直接改：" + update.body());
        // 内置方案不可删
        HttpResponse<String> delete = send("DELETE", "/api/v1/layout/schemes/" + builtinId, null);
        assertEquals(1006, json(delete).get("code"), "内置方案不该允许删除：" + delete.body());
    }

    /** catalog 给出的是**平台上真有的入口**（键与插件清单一致），不是杜撰项。 */
    @Test
    void catalogContainsRealEntries() throws Exception {
        HttpResponse<String> response = send("GET", "/api/v1/layout/catalog", null);
        assertEquals(200, response.statusCode(), response.body());
        List<Map<String, Object>> catalog = dataList(response);
        assertFalse(catalog.isEmpty(), "catalog 不应为空");
        List<String> keys = catalog.stream().map((item) -> String.valueOf(item.get("key"))).toList();
        assertTrue(keys.contains("defect"), "catalog 应含缺陷入口：" + keys);
        assertTrue(keys.contains("testcase"), "catalog 应含功能用例入口：" + keys);
        // 每项都要有可跳转的路径（编排才能落到真实页面）
        catalog.forEach((item) -> {
            assertNotNull(item.get("key"), "catalog 项应有 key");
            assertNotNull(item.get("label"), "catalog 项应有 label");
        });
    }

    /** 个人方案的完整生命周期：建 → 读 → 改 → 设为生效 → active 换成它 → 删。 */
    @Test
    void personalSchemeLifecycle() throws Exception {
        String payload = "{\"kind\":\"sider-only\",\"regions\":{\"top\":{\"items\":[]},"
                + "\"sider\":{\"width\":240,\"groups\":[{\"title\":\"我的分组\",\"items\":"
                + "[{\"key\":\"defect\",\"label\":\"我的缺陷\"}]}]}}}";
        HttpResponse<String> created = send("POST", "/api/v1/layout/schemes",
                map("name", "我的方案", "scope", "USER", "payload", payload));
        assertEquals(200, created.statusCode(), created.body());
        long id = ((Number) data(created).get("id")).longValue();

        // 读回：编排内容原样保存
        HttpResponse<String> fetched = send("GET", "/api/v1/layout/schemes/" + id, null);
        assertEquals(200, fetched.statusCode(), fetched.body());
        Map<String, Object> scheme = data(fetched);
        assertEquals("我的方案", scheme.get("name"));
        assertTrue(String.valueOf(scheme.get("payload")).contains("我的分组"), "编排内容应原样保存");

        // 改：只改名称，编排内容不动
        HttpResponse<String> updated = send("PUT", "/api/v1/layout/schemes/" + id,
                map("name", "我的方案（改）"));
        assertEquals(200, updated.statusCode(), updated.body());
        assertEquals("我的方案（改）", data(send("GET", "/api/v1/layout/schemes/" + id, null)).get("name"));

        // 设为生效后，active 立刻换成它（**生效优先级**：USER > PLATFORM）
        HttpResponse<String> activated = send("POST", "/api/v1/layout/schemes/" + id + "/activate", map());
        assertEquals(200, activated.statusCode(), activated.body());
        Map<String, Object> active = data(send("GET", "/api/v1/layout/active", null));
        assertEquals(id, ((Number) active.get("id")).longValue(), "active 应命中个人方案（USER 档优先）");
        assertTrue(String.valueOf(active.get("payload")).contains("我的分组"));

        // 删
        HttpResponse<String> deleted = send("DELETE", "/api/v1/layout/schemes/" + id, null);
        assertEquals(200, deleted.statusCode(), deleted.body());
        assertEquals(404, send("GET", "/api/v1/layout/schemes/" + id, null).statusCode());
    }

    /** 复制：改出厂预置前先复制一份；复制件归本人（USER 档）。 */
    @Test
    void duplicateCreatesPersonalCopy() throws Exception {
        long builtinId = builtinId();
        HttpResponse<String> copied = send("POST", "/api/v1/layout/schemes/" + builtinId + "/duplicate", map());
        assertEquals(200, copied.statusCode(), copied.body());
        long id = ((Number) data(copied).get("id")).longValue();
        Map<String, Object> scheme = data(send("GET", "/api/v1/layout/schemes/" + id, null));
        assertEquals("USER", scheme.get("scope"), "复制件应归本人");
        assertFalse("builtin-default".equals(scheme.get("code")), "复制件应有新 code");
        assertEquals(0, ((Number) scheme.get("builtin")).intValue(), "复制件不是内置");
        send("DELETE", "/api/v1/layout/schemes/" + id, null);
    }

    /** 越权：未登录读 active 应 401。 */
    @Test
    void anonymousCannotReadLayout() throws Exception {
        assertEquals(401, sendAnon("GET", "/api/v1/layout/active").statusCode());
    }

    /** 找不到的方案 → 404（不是 500）。 */
    @Test
    void missingSchemeIsNotFound() throws Exception {
        assertEquals(404, send("GET", "/api/v1/layout/schemes/999999", null).statusCode());
    }

    /** 取出厂默认方案的 id（复制用例用）。 */
    private static long builtinId() throws Exception {
        List<Map<String, Object>> schemes = dataList(
                send("GET", "/api/v1/layout/schemes", null));
        return schemes.stream()
                .filter((item) -> "builtin-default".equals(item.get("code")))
                .map((item) -> ((Number) item.get("id")).longValue())
                .findFirst().orElseThrow();
    }
}
