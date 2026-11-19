package com.bb_docs.hermitix.mock.server.mq.context;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MQ 请求上下文：destination/载荷/头/属性。
 */
class MqRequestContextTest {

    @Test
    @DisplayName("取值与属性读写")
    void gettersAndAttributes() {
        MqRequestContext c = new MqRequestContext("/queue/x",
            "body".getBytes(StandardCharsets.UTF_8),
            Map.of("correlation-id", "c1"),
            "10.0.0.1");

        assertEquals("/queue/x", c.getDestination());
        assertEquals("body", c.getPayloadText());
        assertEquals("c1", c.getHeader("correlation-id"));
        assertEquals("10.0.0.1", c.getClientIp());
        assertEquals("mq", c.getProtocol());
        assertTrue(c.getQueryParams().isEmpty());
        assertTrue(c.getPathParams().isEmpty());

        c.setAttribute("k", 1);
        assertEquals(1, c.getAttribute("k"));
        c.removeAttribute("k");
        assertFalse(c.hasAttribute("k"));
    }

    @Test
    @DisplayName("null 载荷/头归一（不 NPE）")
    void nullsNormalized() {
        MqRequestContext c = new MqRequestContext("/q", null, null, null);
        assertEquals(0, c.getPayload().length);
        assertTrue(c.getHeaders().isEmpty());
        assertEquals("unknown", c.getClientIp());
    }

    @Test
    @DisplayName("STOMP 头值为 null ⇒ 空列表（不 NPE）")
    void nullHeaderValue() {
        java.util.Map<String, String> h = new java.util.LinkedHashMap<>();
        h.put("H", null);
        h.put("K", "v");
        MqRequestContext c = new MqRequestContext("/q", new byte[0], h, "1.2.3.4");

        assertEquals(java.util.List.of(), c.getHeaders().get("H"), "null 头值应为空列表");
        assertEquals(java.util.List.of("v"), c.getHeaders().get("K"));
    }
}
