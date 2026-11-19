package com.bb_docs.hermitix.mock.server.tcp.context;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TCP 请求上下文：载荷/头/查询/路径参数/属性读写。
 */
class TcpRequestContextTest {

    @Test
    @DisplayName("取值与属性读写")
    void gettersAndAttributes() {
        TcpRequestContext c = new TcpRequestContext(
            "hello".getBytes(StandardCharsets.UTF_8),
            Map.of("h", List.of("v")),
            Map.of("q", List.of("1")),
            Map.of("p", "x"),
            "1.2.3.4");

        assertEquals("hello", c.getPayloadText());
        assertArrayEquals("hello".getBytes(StandardCharsets.UTF_8), c.getPayload());
        assertEquals("v", c.getHeader("h"));
        assertEquals(List.of("1"), c.getQueryParams().get("q"));
        assertEquals("x", c.getPathParams().get("p"));
        assertEquals("1.2.3.4", c.getClientIp());
        assertEquals("tcp", c.getProtocol());
        assertTrue(c.getTimestamp() > 0);

        c.setAttribute("k", "a");
        assertEquals("a", c.getAttribute("k"));
        assertTrue(c.hasAttribute("k"));
        c.removeAttribute("k");
        assertFalse(c.hasAttribute("k"));
        assertEquals("dflt", c.getAttribute("missing", "dflt"));
    }

    @Test
    @DisplayName("null 入参归一（不 NPE）")
    void nullsNormalized() {
        TcpRequestContext c = new TcpRequestContext(null, null, null, null, null);
        assertEquals("", c.getPayloadText());
        assertEquals(0, c.getPayload().length);
        assertTrue(c.getHeaders().isEmpty());
        assertTrue(c.getQueryParams().isEmpty());
        assertTrue(c.getPathParams().isEmpty());
        assertEquals("unknown", c.getClientIp());
    }
}
