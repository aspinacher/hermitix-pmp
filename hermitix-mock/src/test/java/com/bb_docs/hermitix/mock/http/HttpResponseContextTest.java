package com.bb_docs.hermitix.mock.server.http;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * HTTP 响应上下文：响应头大小写不敏感、默认头、便捷内容类型方法。
 */
class HttpResponseContextTest {

    @Test
    @DisplayName("边界：setPayloadText(null)/body(null)/setHeaders(null)/setHeader(null,..)/枚举 status")
    void edgeNulls() {
        HttpResponseContext r = new HttpResponseContext();
        r.setPayloadText(null);
        assertEquals(0, r.getResponseBytes().length, "null 文本体归一为空");

        r.body(null);
        assertEquals("", r.getBody(), "null body 归一为空");

        r.setHeaders(null);              // 不 NPE
        assertDoesNotThrow(() -> r.setHeader(null, "x"), "头名为 null 应忽略（TreeMap 比较器遇 null 键会 NPE）");
        assertFalse(r.getHeaders().isEmpty(), "默认头仍在");

        r.status(io.netty.handler.codec.http.HttpResponseStatus.CREATED);
        assertEquals(201, r.getStatusCode());
    }

    @Test
    @DisplayName("二进制/非 UTF-8 体原样保留（不经 String 往返破坏）")
    void binaryPayloadRoundTrips() throws Exception {
        HttpResponseContext r = new HttpResponseContext();
        byte[] gbk = "中文报文".getBytes("GBK");
        r.setPayload(gbk);
        assertArrayEquals(gbk, r.getResponseBytes(), "GBK/二进制体应原样保留（此前经 UTF-8 String 往返被替换为 U+FFFD）");
    }

    @Test
    @DisplayName("响应头大小写不敏感：setHeader 小写、get 大写也能取到")
    void headerCaseInsensitive() {
        HttpResponseContext r = new HttpResponseContext();
        r.setHeader("content-type", "text/plain; charset=utf-8");
        assertEquals("text/plain; charset=utf-8", r.getHeaders().get("Content-Type"));
        assertEquals("text/plain; charset=utf-8", r.getHeaders().get("CONTENT-TYPE"));
    }

    @Test
    @DisplayName("默认头与状态：JSON、200、空体")
    void defaults() {
        HttpResponseContext r = new HttpResponseContext();
        assertEquals("application/json; charset=utf-8", r.getHeaders().get("Content-Type"));
        assertEquals(200, r.getStatusCode());
        assertEquals("", r.getBody());
        assertEquals(0, r.getResponseBytes().length);
    }

    @Test
    @DisplayName("便捷类型方法设置对应 Content-Type 与体")
    void convenienceTypes() {
        HttpResponseContext r = new HttpResponseContext().text("hi");
        assertEquals("text/plain; charset=utf-8", r.getHeaders().get("Content-Type"));
        assertEquals("hi", r.getBody());

        r.html("<b>");
        assertEquals("text/html; charset=utf-8", r.getHeaders().get("Content-Type"));

        r.xml("<a/>");
        assertEquals("application/xml; charset=utf-8", r.getHeaders().get("Content-Type"));

        r.json(Map.of("k", 1));
        assertEquals("application/json; charset=utf-8", r.getHeaders().get("Content-Type"));
        assertTrue(r.getBody().contains("\"k\""));

        r.status(404);
        assertEquals(404, r.getStatusCode());
    }
}
