package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.common.ErrorCode;
import com.bb_docs.hermitix.orbit.data.LayoutStore;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link LayoutRoutes} 的**方案侧**用例：读权限分档、建 / 改 / 删 / 激活 / 复制、编排内容取值。
 *
 * <p>清单 / 生效侧见 {@link LayoutRoutesTests}。</p>
 *
 * <p>钉住：① **权限分档**（读：只对归属方与管理员；写：平台 / 角色档要管理员、个人档仅本人）；
 * ② **分档归属推导**（PROJECT 显式与取当前项目、ROLE 缺省 null、USER 未登录拒建、空白名回落）；
 * ③ **编排内容取值**（payload 字符串原样、平铺 body 即编排、缺省 `{}`）；
 * ④ **出厂预置的只读性**（不可直接改 / 删，要复制成个人档）。</p>
 *
 * <p><b>未覆盖面（如实留白，均不可达防御尾巴）</b>：`activate`/`duplicate` 的 `client == null` 默认
 * （`client` 列 `not null`）、`builtinPayload` 的「资源缺失 / 读失败」两条兜底（资源随包发布）——随 D3 excludes。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class LayoutSchemeRoutesTests extends LayoutRoutesTestBase {

    // ── 方案详情：读权限 ────────────────────────────────────────────────

    @Test
    void schemeDetailEnforcesReadPermission() {
        long mine = store.insert("mine", "我的", "pc", LayoutStore.SCOPE_USER, "user:1", "{}", false, false, "2026-01-01 00:00:00");

        assertEquals("mine",
                data(call("GET", "/api/v1/layout/schemes/" + mine, user(1L, false), null, null)).get("code"));

        ApiException forbidden = assertThrows(ApiException.class,
                () -> call("GET", "/api/v1/layout/schemes/" + mine, user(2L, false), null, null));
        assertEquals(ErrorCode.FORBIDDEN, forbidden.getCode(), "别人的个人方案不可读");

        ApiException missing = assertThrows(ApiException.class,
                () -> call("GET", "/api/v1/layout/schemes/999999", user(1L, false), null, null));
        assertEquals(ErrorCode.NOT_FOUND, missing.getCode());
    }

    // ── 新建 / 改 / 删 / 激活 / 复制 ──────────────────────────────────

    @Test
    void createDefaultsToUserScopeAndRejectsDuplicateCode() {
        Map<String, Object> created = data(call("POST", "/api/v1/layout/schemes", user(1L, false), null,
                Map.of("name", "我的布局")));
        String code = String.valueOf(created.get("code"));
        assertTrue(code.startsWith("custom-"), "没给 code 应自动生成：" + code);

        Map<String, Object> row = store.byCode(code);
        assertEquals(LayoutStore.SCOPE_USER, row.get("scope"), "缺省个人档");
        assertEquals("user:1", row.get("owner"), "个人档归本人");
        assertEquals("我的布局", row.get("name"));
        assertEquals("{}", row.get("payload"), "既没 payload 也没平铺内容 → 空编排");

        ApiException dup = assertThrows(ApiException.class, () -> call("POST", "/api/v1/layout/schemes",
                user(1L, false), null, Map.of("code", code)));
        assertEquals(ErrorCode.CONFLICT, dup.getCode(), "同编码第二次应冲突");
    }

    @Test
    void createCoercesScopeAndNormalizesRoleOwner() {
        // 非法 scope 回落到缺省档（USER）
        Map<String, Object> created = data(call("POST", "/api/v1/layout/schemes", user(1L, false), null,
                Map.of("name", "X", "scope", "GALAXY")));
        assertEquals(LayoutStore.SCOPE_USER, store.byCode(String.valueOf(created.get("code"))).get("scope"));

        // ROLE 档要管理员；owner 归一成 role: 前缀
        Map<String, Object> role = data(call("POST", "/api/v1/layout/schemes", user(1L, true), null,
                Map.of("name", "角色布局", "scope", "role", "owner", "ADMIN")));
        assertEquals("role:ADMIN", store.byCode(String.valueOf(role.get("code"))).get("owner"));
        // 已带前缀的原样
        Map<String, Object> prefixed = data(call("POST", "/api/v1/layout/schemes", user(1L, true), null,
                Map.of("name", "角色布局2", "scope", "role", "owner", "role:QA")));
        assertEquals("role:QA", store.byCode(String.valueOf(prefixed.get("code"))).get("owner"));
    }

    @Test
    void createRequiresAdminForPlatformScope() {
        ApiException forbidden = assertThrows(ApiException.class, () -> call("POST", "/api/v1/layout/schemes",
                user(1L, false), null, Map.of("name", "平台布局", "scope", "platform")));
        assertEquals(ErrorCode.FORBIDDEN, forbidden.getCode(), "平台档要管理员");
    }

    @Test
    void updateRejectsBuiltinAndAppliesChanges() {
        routes().seedBuiltin();
        long builtinId = idOf(LayoutStore.BUILTIN_DEFAULT_CODE);

        ApiException locked = assertThrows(ApiException.class, () -> call("PUT",
                "/api/v1/layout/schemes/" + builtinId, user(1L, true), null, Map.of("name", "改")));
        assertEquals(ErrorCode.BUSINESS, locked.getCode(), "出厂预置不可直接改");

        long mine = store.insert("mine", "旧名", "pc", LayoutStore.SCOPE_USER, "user:1", "{}", false, false, "2026-01-01 00:00:00");
        Map<String, Object> out = data(call("PUT", "/api/v1/layout/schemes/" + mine, user(1L, false), null,
                Map.of("name", "新名", "payload", "{\"kind\":\"new\"}")));
        assertEquals(true, out.get("updated"));
        assertEquals("新名", store.byId(mine).get("name"));
        assertEquals("{\"kind\":\"new\"}", store.byId(mine).get("payload"));
    }

    @Test
    void removeRejectsBuiltinAndDeletesOwn() {
        routes().seedBuiltin();
        long builtinId = idOf(LayoutStore.BUILTIN_DEFAULT_CODE);

        ApiException locked = assertThrows(ApiException.class, () -> call("DELETE",
                "/api/v1/layout/schemes/" + builtinId, user(1L, true), null, null));
        assertEquals(ErrorCode.BUSINESS, locked.getCode(), "出厂预置不可删");

        long mine = store.insert("mine", "我的", "pc", LayoutStore.SCOPE_USER, "user:1", "{}", false, false, "2026-01-01 00:00:00");
        assertEquals(true, data(call("DELETE", "/api/v1/layout/schemes/" + mine, user(1L, false), null, null))
                .get("deleted"));
        assertNull(store.byId(mine));
    }

    @Test
    void activateMakesItTheScopesOnlyDefault() {
        long first = store.insert("a", "A", "pc", LayoutStore.SCOPE_USER, "user:1", "{}", true, false, "2026-01-01 00:00:00");
        long second = store.insert("b", "B", "pc", LayoutStore.SCOPE_USER, "user:1", "{}", false, false, "2026-01-01 00:00:00");

        Map<String, Object> out = data(call("POST", "/api/v1/layout/schemes/" + second + "/activate",
                user(1L, false), null, null));
        assertEquals(true, out.get("activated"));
        assertEquals(LayoutStore.SCOPE_USER, out.get("scope"));
        assertEquals("user:1", out.get("owner"));
        assertEquals(1, ((Number) store.byId(second).get("isDefault")).intValue());
        assertEquals(0, ((Number) store.byId(first).get("isDefault")).intValue(), "同档旧默认应被清掉");
    }

    @Test
    void duplicateCopiesBuiltinIntoUserScope() {
        routes().seedBuiltin();
        long builtinId = idOf(LayoutStore.BUILTIN_DEFAULT_CODE);

        // 出厂预置是 PLATFORM 档：复制它要管理员（也是「改预置前先复制」的入口）
        Map<String, Object> out = data(call("POST", "/api/v1/layout/schemes/" + builtinId + "/duplicate",
                user(1L, true), null, null));
        long copyId = ((Number) out.get("id")).longValue();
        Map<String, Object> copy = store.byId(copyId);
        assertEquals(LayoutStore.SCOPE_USER, copy.get("scope"), "副本归个人档");
        assertEquals("user:1", copy.get("owner"));
        assertTrue(String.valueOf(copy.get("name")).endsWith("（副本）"));
        assertTrue(String.valueOf(copy.get("code")).startsWith("copy-" + LayoutStore.BUILTIN_DEFAULT_CODE));
        assertEquals("pc", copy.get("client"), "端维度随源方案");
    }

    // ── 编排内容取值（payloadOf） ─────────────────────────────────────

    @Test
    void payloadStringIsStoredVerbatim() {
        Map<String, Object> created = data(call("POST", "/api/v1/layout/schemes", user(1L, false), null,
                Map.of("name", "P", "payload", "{\"kind\":\"sider-only\"}")));
        assertEquals("{\"kind\":\"sider-only\"}", store.byCode(String.valueOf(created.get("code"))).get("payload"));
    }

    /** 平铺形态：顶层直接给 `regions`（不带 payload 包装）时，**整份 body 即编排内容**。 */
    @Test
    void flatBodyWithRegionsIsStoredAsPayload() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "平铺");
        body.put("kind", "sider-only");
        body.put("regions", Map.of("sider", Map.of("groups", List.of())));

        Map<String, Object> created = data(call("POST", "/api/v1/layout/schemes", user(1L, false), null, body));
        String payload = String.valueOf(store.byCode(String.valueOf(created.get("code"))).get("payload"));
        assertTrue(payload.contains("sider-only"), "平铺的 kind 要进编排内容：" + payload);
        assertTrue(payload.contains("regions"), "平铺的 regions 要进编排内容：" + payload);
    }

    /** 出厂资源读不到时的兜底编排（包能起来、内容少而不是崩）。 */
    @Test
    void builtinPayloadIsReadableResource() {
        String payload = LayoutRoutes.builtinPayload();
        assertNotNull(payload);
        assertTrue(payload.contains("regions"), "出厂方案资源应是一份真编排：" + payload);
    }

    // ── 分派边界：端维度 / 归属推导 / 取值 ──────────────────────────────

    @Test
    void createStoresClientFromBodyWithFallback() {
        Map<String, Object> mobile = data(call("POST", "/api/v1/layout/schemes", user(1L, false), null,
                Map.of("name", "手机端", "client", "mobile")));
        assertEquals("mobile", store.byCode(String.valueOf(mobile.get("code"))).get("client"));

        Map<String, Object> bad = data(call("POST", "/api/v1/layout/schemes", user(1L, false), null,
                Map.of("name", "电视端", "client", "tv")));
        assertEquals("pc", store.byCode(String.valueOf(bad.get("code"))).get("client"), "未知端维度回落 pc");
    }

    @Test
    void createBlanksNameFallsBackToDefaultName() {
        Map<String, Object> created = data(call("POST", "/api/v1/layout/schemes", user(1L, false), null,
                Map.of("name", "   ")));
        assertEquals("未命名方案", store.byCode(String.valueOf(created.get("code"))).get("name"),
                "空白名 → 默认名（不存一串空格）");
    }

    @Test
    void createWithAnonymousUserCannotMakeUserScheme() {
        ApiException forbidden = assertThrows(ApiException.class, () -> call("POST", "/api/v1/layout/schemes",
                user(null, false), null, Map.of("name", "匿名")));
        assertEquals(ErrorCode.FORBIDDEN, forbidden.getCode(), "未登录不能建个人方案");
    }

    @Test
    void createDerivesProjectOwnerFromBodyAndContext() {
        Map<String, Object> explicit = data(call("POST", "/api/v1/layout/schemes", user(1L, true), null,
                Map.of("name", "项目布局", "scope", "PROJECT", "owner", "project:9")));
        assertEquals("project:9", store.byCode(String.valueOf(explicit.get("code"))).get("owner"),
                "显式给归属原样用");

        ScriptContext ctx = user(1L, true);
        ctx.project = new LinkedHashMap<>(Map.of("id", 10L, "slug", "alpha"));
        Map<String, Object> derived = data(call("POST", "/api/v1/layout/schemes", ctx, null,
                Map.of("name", "项目布局2", "scope", "PROJECT")));
        assertEquals("project:10", store.byCode(String.valueOf(derived.get("code"))).get("owner"),
                "未给归属 → 取当前项目（ctx.project）");
    }

    @Test
    void createRoleScopeWithoutOwnerStoresNullOwner() {
        Map<String, Object> created = data(call("POST", "/api/v1/layout/schemes", user(1L, true), null,
                Map.of("name", "角色布局", "scope", "role")));
        assertNull(store.byCode(String.valueOf(created.get("code"))).get("owner"),
                "角色档没给 owner → null（不硬编一个角色）");
    }
}
