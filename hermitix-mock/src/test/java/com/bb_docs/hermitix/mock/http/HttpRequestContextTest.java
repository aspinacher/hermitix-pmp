package com.bb_docs.hermitix.mock.server.http;

import io.netty.handler.codec.http.HttpMethod;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * HTTP 请求上下文：请求头大小写不敏感（契约 RequestContext.getHeaders()「Key 不区分大小写」）。
 */
class HttpRequestContextTest {

    private HttpRequestContext ctxWith(Map<String, List<String>> headers) {
        return new HttpRequestContext("/p", HttpMethod.GET, headers,
            Map.of(), new byte[0], Map.of(), "127.0.0.1");
    }

    @Test
    @DisplayName("请求头查找不区分大小写：客户端发 Content-Type，脚本读 content-type 也能取到")
    void headerLookupCaseInsensitive() {
        HttpRequestContext ctx = ctxWith(Map.of("Content-Type", List.of("application/json")));

        assertEquals("application/json", ctx.getHeader("content-type"));
        assertEquals("application/json", ctx.getHeader("CONTENT-TYPE"));
        assertEquals("application/json", ctx.getHeader("Content-Type"));
        assertEquals(List.of("application/json"), ctx.getHeaderValues("content-TYPE"));
    }

    @Test
    @DisplayName("同键不同大小写视为同一头，多值合并")
    void sameHeaderDifferentCaseMerges() {
        HttpRequestContext ctx = ctxWith(new java.util.LinkedHashMap<>() {{
            put("X-Trace", List.of("a"));
            put("x-trace", List.of("b"));
        }});

        assertEquals(List.of("a", "b"), ctx.getHeaderValues("X-TRACE"));
    }

    @Test
    @DisplayName("由 Netty 头构造：一次遍历成大小写不敏感表，同键不同大小写合并")
    void fromNettyHeadersCaseInsensitive() {
        io.netty.handler.codec.http.DefaultHttpHeaders h = new io.netty.handler.codec.http.DefaultHttpHeaders();
        h.add("X-Trace", "abc");
        h.add("x-trace", "def");                    // 同键不同大小写
        h.add("Content-Type", "application/json");

        HttpRequestContext c = HttpRequestContext.fromNettyHeaders(
            "/p", HttpMethod.GET, h, Map.of(), new byte[0], Map.of(), "1.2.3.4");

        assertEquals(List.of("abc", "def"), c.getHeaderValues("X-TRACE"), "同键不同大小写应合并");
        assertEquals("application/json", c.getHeader("content-type"), "查找不区分大小写");
    }

    @Test
    @DisplayName("fromNettyHeaders(null 头)：归一为空表，不 NPE")
    void fromNettyHeadersNull() {
        HttpRequestContext c = HttpRequestContext.fromNettyHeaders(
            "/p", HttpMethod.GET, null, null, null, null, "x");
        assertTrue(c.getHeaders().isEmpty());
        assertTrue(c.getQueryParams().isEmpty());
    }

    @Test
    @DisplayName("未知名返回 null，不抛异常")
    void missingHeader() {
        HttpRequestContext ctx = ctxWith(Map.of());
        assertNull(ctx.getHeader("Nope"));
        assertNull(ctx.getHeaderValues("Nope"));
    }

    @Test
    @DisplayName("getPayload 返回原始字节（二进制/非 UTF-8 请求体原样）")
    void rawPayloadPreserved() throws Exception {
        byte[] gbk = "中文".getBytes("GBK");
        HttpRequestContext c = new HttpRequestContext("/p", HttpMethod.POST,
            Map.of(), Map.of(), gbk, Map.of(), "127.0.0.1");
        assertArrayEquals(gbk, c.getPayload(), "原始字节应原样（此前经 UTF-8 String 往返被破坏）");
    }

    @Test
    @DisplayName("取值访问器：uri/method/methodName/queryParams/pathParams/body/protocol")
    void accessors() {
        HttpRequestContext c = new HttpRequestContext("/api/x", HttpMethod.POST,
            Map.of("H", List.of("1")), Map.of("q", List.of("v")),
            "hi".getBytes(java.nio.charset.StandardCharsets.UTF_8), Map.of("id", "9"), "1.2.3.4");

        assertEquals("/api/x", c.getUri());
        assertEquals(HttpMethod.POST, c.getMethod());
        assertEquals("POST", c.getMethodName());
        assertEquals(Map.of("q", List.of("v")), c.getQueryParams());
        assertEquals(List.of("v"), c.getQueryParamValues("q"));
        assertEquals("hi", c.getBody());
        assertEquals("9", c.getPathParam("id"));
        assertEquals("9", c.getPathParams().get("id"));
        assertEquals("http", c.getProtocol());
    }

    @Test
    @DisplayName("构造容错：headers/queryParams/payload/pathParams 为 null ⇒ 空值，不 NPE")
    void nullCollections() {
        HttpRequestContext c = new HttpRequestContext("/p", HttpMethod.GET, null, null, null, null, "x");
        assertTrue(c.getHeaders().isEmpty(), "null 头应归一为空映射");
        assertTrue(c.getQueryParams().isEmpty());
        assertTrue(c.getPathParams().isEmpty());
        assertArrayEquals(new byte[0], c.getPayload(), "null 载荷应归一为空字节");
        assertEquals("", c.getBody());
    }
}
