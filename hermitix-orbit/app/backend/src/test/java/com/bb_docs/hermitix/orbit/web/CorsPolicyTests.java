package com.bb_docs.hermitix.orbit.web;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **跨源访问（CORS）**的判定与响应头（S-232 P1：前后端分离部署的第一道坎）。
 *
 * <p>钉四件事：① 允许的来源**回显具体值**（不是 {@code *}）；② 预检（OPTIONS）
 * **可识别**（要在业务管线之前拦下，否则路由表里没有 OPTIONS ⇒ 404 ⇒ 浏览器报「CORS 策略缺失」）；
 * ③ 不允许的来源**不加** CORS 头；④ 同源请求（无 {@code Origin}）**不受影响**。</p>
 *
 * @author aspinacher
 * @since 2026-11-09
 */
class CorsPolicyTests {

    /** 允许的来源 ⇒ 回显该来源 + 放行头齐全。 */
    @Test
    void allowedOriginGetsCorsHeaders() {
        CorsPolicy policy = new CorsPolicy("https://app.example.com");

        Map<String, String> headers = policy.headersFor("GET", "https://app.example.com");

        assertEquals("https://app.example.com", headers.get("Access-Control-Allow-Origin"));
        assertTrue(headers.get("Access-Control-Allow-Headers").contains("Authorization"),
                "令牌走 Authorization 头 ⇒ 必须放行");
        assertTrue(headers.get("Access-Control-Allow-Methods").contains("POST"));
        assertTrue(headers.get("Access-Control-Expose-Headers").contains("X-Request-Id"),
                "前端要读 TID ⇒ 必须暴露该响应头");
    }

    /** 预检（OPTIONS）可识别。 */
    @Test
    void preflightIsRecognized() {
        assertTrue(CorsPolicy.isPreflight("OPTIONS"));
        assertTrue(CorsPolicy.isPreflight("options"));
        assertFalse(CorsPolicy.isPreflight("GET"));
    }

    /** 不允许的来源 ⇒ **不加** CORS 头（加了反而像「允许」）。 */
    @Test
    void disallowedOriginGetsNoHeaders() {
        CorsPolicy policy = new CorsPolicy("https://app.example.com");

        Map<String, String> headers = policy.headersFor("GET", "https://evil.example.com");

        assertTrue(headers.isEmpty(), "不允许的来源不应带 CORS 头");
    }

    /** 同源请求（无 Origin 头）⇒ 不受影响，也不加头。 */
    @Test
    void sameOriginRequestIsUntouched() {
        CorsPolicy policy = new CorsPolicy("https://app.example.com");

        assertTrue(policy.headersFor("GET", null).isEmpty(), "同源请求不加 CORS 头");
        assertTrue(policy.headersFor("GET", "").isEmpty());
    }

    /** 来源比对**大小写不敏感**、忽略尾斜杠。 */
    @Test
    void originMatchIgnoresCaseAndTrailingSlash() {
        CorsPolicy policy = new CorsPolicy("https://App.Example.com/");
        assertTrue(policy.allows("https://app.example.com"));
        assertTrue(policy.allows("https://APP.EXAMPLE.COM"));
        assertFalse(policy.allows("https://other.example.com"));
    }

    /** 多个来源 ⇒ 逐个放行。 */
    @Test
    void multipleOriginsAreAllAllowed() {
        CorsPolicy policy = new CorsPolicy("https://a.example.com, https://b.example.com");
        assertTrue(policy.allows("https://a.example.com"));
        assertTrue(policy.allows("https://b.example.com"));
        assertFalse(policy.allows("https://c.example.com"));
    }

    /** 全放行（{@code *}）。 */
    @Test
    void wildcardAllowsEverything() {
        CorsPolicy policy = new CorsPolicy("*");
        assertTrue(policy.allows("https://anything.example.com"));
        assertTrue(policy.isAllowAll());
    }

    /** 空配置 ⇒ 不放行任何跨源（默认最严）。 */
    @Test
    void emptyConfigAllowsNoCrossOrigin() {
        CorsPolicy policy = new CorsPolicy("");
        assertFalse(policy.allows("https://app.example.com"));
        assertEquals(0, policy.allowedCount());
    }

    /**
     * **两种来源取并集**（环境变量 + 配置项）——**都只能加、不能收**。
     *
     * <p>「配置的两种来源」最常见的坑是**互相覆盖**（后写的把先写的顶掉），
     * 取并集则不会意外收紧。</p>
     */
    @Test
    void mergedTakesUnionOfBothSources() {
        CorsPolicy policy = CorsPolicy.merged("https://a.example.com", "https://b.example.com");
        assertTrue(policy.allows("https://a.example.com"), "环境变量那份要生效");
        assertTrue(policy.allows("https://b.example.com"), "配置项那份也要生效");
    }

    /** 并集里任一份是 {@code *} ⇒ 全放行。 */
    @Test
    void mergedWithWildcardAllowsEverything() {
        CorsPolicy policy = CorsPolicy.merged("https://a.example.com", "*");
        assertTrue(policy.isAllowAll());
    }

    /**
     * **配置改了即时生效**（不必重启）——与平台多数配置同口径。
     *
     * <p>若在构造时把来源固定住，管理员改完 `cors.origins` 要重启才生效，
     * 且「加了来源却没生效」很难排查。</p>
     */
    @Test
    void livePolicyReadsSourcesOnEveryCall() {
        String[] current = {""};
        CorsPolicy policy = CorsPolicy.mergedLive(() -> current[0]);

        assertFalse(policy.allows("https://app.example.com"), "初始没配 ⇒ 不放行");

        current[0] = "https://app.example.com";
        assertTrue(policy.allows("https://app.example.com"), "改了配置 ⇒ 立即放行（不必重启）");
    }
}
