package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.data.LayoutStore;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link LayoutRoutes} 的**清单 / 生效侧**用例：清单合并与去重、生效回落链、端维度取参。
 *
 * <p>方案侧（建改删激活复制、读权限、编排内容取值）见 {@link LayoutSchemeRoutesTests}。</p>
 *
 * <p>钉住四类：① **清单合并**（插件菜单 + 插件前端页 + 宿主内置，按 key 去重、纯分组菜单取子项路径、
 * adminOnly 宿主项按角色过滤）；② **生效回落链**（USER > … > PLATFORM > 出厂资源）；
 * ③ **端维度取参**（合法 / 未知 / 缺省）；④ **自检助手**（{@code sqlKey} 回目录里的 SQL）。</p>
 *
 * <p><b>未覆盖面（如实留白，均不可达防御尾巴）</b>：`catalog` 里「routes 非 List / 条目非 Map」两条 continue
 * （`frontendsFor` 只会给出 `List<Map>`）、`truthy` 的 `null` 分支与 `activate`/`duplicate` 的 `client == null`
 * 默认（`client` / `builtin` 列皆 `not null`）——随 D3 excludes。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class LayoutRoutesTests extends LayoutRoutesTestBase {

    // ── 清单合并 ────────────────────────────────────────────────────────

    @Test
    void catalogMergesMenusFrontendsAndHostEntries() {
        plugins.register(plugin("demo",
                List.of(menu("home", "首页", "/home", null),
                        menu("ops", "运维中心", null, null),               // 纯分组：自身无落点
                        menu("ops-jobs", "任务", "/ops/jobs", "ops")),
                List.of(route("board", "/board", "看板", "dashboard", null))));

        List<Map<String, Object>> items = list(call("GET", "/api/v1/layout/catalog", user(1L, false), null, null));

        assertNotNull(byKey(items, "home"), "插件菜单应进清单");
        // 纯分组菜单的目标路径取它第一个有 path 的子菜单
        assertEquals("/ops/jobs", byKey(items, "ops").get("path"), "分组菜单回填子项路径");
        // 前端页面并入：label 取 title、icon 带上、order=900、builtin
        Map<String, Object> board = byKey(items, "board");
        assertEquals("看板", board.get("label"));
        assertEquals("/board", board.get("path"));
        assertEquals("dashboard", board.get("icon"));
        assertEquals(900, ((Number) board.get("order")).intValue());
        assertEquals(true, board.get("builtin"));
        // 宿主内置入口也在（如平台概览）
        assertNotNull(byKey(items, "/"), "宿主内置入口应进清单");
    }

    @Test
    void catalogDedupesByKeyFirstWins() {
        // 插件菜单与前端页面用同一个 key：先到的（菜单）胜出，后者不重复进清单
        plugins.register(plugin("demo",
                List.of(menu("dup", "菜单里的", "/menu", null)),
                List.of(route("dup", "/front", "前端里的", null, null))));

        List<Map<String, Object>> items = list(call("GET", "/api/v1/layout/catalog", user(1L, false), null, null));
        long count = items.stream().filter(item -> "dup".equals(item.get("key"))).count();
        assertEquals(1, count, "同 key 只留一条");
        assertEquals("/menu", byKey(items, "dup").get("path"), "先到的菜单胜出");
    }

    @Test
    void catalogHidesAdminOnlyHostEntriesFromNonAdmin() {
        List<Map<String, Object>> asUser = list(call("GET", "/api/v1/layout/catalog", user(1L, false), null, null));
        List<Map<String, Object>> asAdmin = list(call("GET", "/api/v1/layout/catalog", user(1L, true), null, null));

        assertNull(byKey(asUser, "/settings/layout"), "非管理员看不到设置各页");
        assertNotNull(byKey(asAdmin, "/settings/layout"), "管理员应看到设置各页");
        assertTrue(byKey(asAdmin, "/") != null && byKey(asUser, "/") != null, "非 adminOnly 项两种角色都看得到");
    }

    // ── 生效回落链 ──────────────────────────────────────────────────────

    @Test
    void activeFallsBackToBuiltinResourceWhenNothingSeeded() {
        Map<String, Object> active = data(call("GET", "/api/v1/layout/active", user(1L, false), null, null));
        assertEquals(LayoutStore.BUILTIN_DEFAULT_CODE, active.get("code"));
        assertEquals(true, active.get("builtin"));
        assertEquals("pc", active.get("client"), "没给 client 参数回落 pc");
        assertEquals(LayoutRoutes.builtinPayload(), active.get("payload"), "回落读出厂资源文件");
    }

    @Test
    void activeReturnsSeededSchemeAndPrefersUserScope() {
        routes().seedBuiltin();   // 种一份 PLATFORM / pc 出厂默认
        assertEquals(LayoutStore.BUILTIN_DEFAULT_CODE,
                data(call("GET", "/api/v1/layout/active", user(1L, false), null, null)).get("code"));

        // 本人有一份默认 → USER 档盖过 PLATFORM
        store.insert("mine", "我的布局", "pc", LayoutStore.SCOPE_USER, "user:1", "{\"kind\":\"x\"}",
                true, false, "2026-11-05");
        Map<String, Object> active = data(call("GET", "/api/v1/layout/active", user(1L, false), null, null));
        assertEquals("mine", active.get("code"));
        assertEquals("pc", active.get("client"));

        // 未登录（无 user 上下文）→ 回落 PLATFORM 出厂默认
        assertEquals(LayoutStore.BUILTIN_DEFAULT_CODE,
                data(call("GET", "/api/v1/layout/active", user(null, false), null, null)).get("code"));
    }

    @Test
    void activeCoercesUnknownClientToPc() {
        store.insert("mine", "我的布局", "pc", LayoutStore.SCOPE_USER, "user:1", "{}", true, false, "2026-11-05");
        Map<String, Object> active = data(call("GET", "/api/v1/layout/active", user(1L, false),
                Map.of("client", "tv"), null));
        assertEquals("pc", active.get("client"), "未知端维度回落 pc");
    }

    @Test
    void activeAcceptsKnownNonPcClient() {
        store.insert("m", "手机布局", "mobile", LayoutStore.SCOPE_USER, "user:1", "{}", true, false, "2026-01-01 00:00:00");

        Map<String, Object> active = data(call("GET", "/api/v1/layout/active", user(1L, false),
                Map.of("client", "mobile"), null));
        assertEquals("mobile", active.get("client"), "合法端维度原样用");
        assertEquals("m", active.get("code"), "按 mobile 档命中");
    }

    // ── 分派边界：去重 / label 回落 / 自检 ──────────────────────────────

    @Test
    void catalogDedupesMenusByKeyWithinPlugin() {
        // 同一插件内两条同 key 菜单：第二条被 seen 拦下（先到先得）
        plugins.register(plugin("demo",
                List.of(menu("home", "首页", "/home", null), menu("home", "重复首页", "/home2", null)), null));

        List<Map<String, Object>> items = list(call("GET", "/api/v1/layout/catalog", user(1L, false), null, null));
        assertEquals(1, items.stream().filter(item -> "home".equals(item.get("key"))).count(),
                "同 key 菜单只留第一条");
        assertEquals("/home", byKey(items, "home").get("path"), "先到者胜");
    }

    @Test
    void catalogLabelFallsBackToKeyWhenRouteHasNoTitle() {
        Map<String, Object> untitled = new LinkedHashMap<>();
        untitled.put("key", "untitled");
        untitled.put("path", "/untitled");            // 刻意不带 title
        plugins.register(loadedPlugin("edge", List.of(), List.of(untitled)));

        Map<String, Object> item = byKey(list(call("GET", "/api/v1/layout/catalog", user(1L, false), null, null)),
                "untitled");
        assertEquals("untitled", item.get("label"), "无 title 的前端页 → label 回落 key");
        assertEquals(true, item.get("builtin"));
    }

    @Test
    void sqlKeyReturnsCatalogSql() {
        assertTrue(LayoutRoutes.sqlKey("kernel.layoutScheme.byId").contains("sys_layout_scheme"),
                "自检助手应回目录里的 SQL（钉住 key 别写错）");
    }
}
