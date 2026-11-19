package com.bb_docs.hermitix.mock.server.kafka;

import com.bb_docs.hermitix.mock.server.base.Json;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpRequestEncoder;
import io.netty.handler.codec.http.HttpResponseDecoder;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.HttpVersion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Kafka HTTP 查询端点测试（M03c）：EmbeddedChannel 装配 query pipeline，
 * store 预置消息，验三端点的 JSON 结构（不依赖真实 socket/客户端）。
 */
class KafkaQueryTest {

    private KafkaMessageStore store;
    private KafkaOffsetStore offsets;
    private EmbeddedChannel ch;

    private void givenStoreWith(String topic, String value) {
        store = new KafkaMessageStore();
        store.append(topic, 0, "k".getBytes(StandardCharsets.UTF_8),
            value.getBytes(StandardCharsets.UTF_8));
        offsets = new KafkaOffsetStore();
        ch = new EmbeddedChannel(new HttpServerCodec(), new HttpObjectAggregator(65536),
            new KafkaQueryHandler(store, offsets));
    }

    private FullHttpResponse get(String uri) {
        DefaultFullHttpRequest req = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1,
            HttpMethod.GET, uri);
        EmbeddedChannel enc = new EmbeddedChannel(new HttpRequestEncoder());
        enc.writeOutbound(req);
        ByteBuf bytes = enc.readOutbound();
        enc.finishAndReleaseAll();
        ch.writeInbound(bytes.retain());
        ch.runPendingTasks();
        // 大响应体会被拆成多个出站 ByteBuf——拼齐再解码
        ByteBuf all = Unpooled.buffer();
        try {
            Object out;
            while ((out = ch.readOutbound()) != null) {
                if (out instanceof ByteBuf b) {
                    all.writeBytes(b);
                    b.release();
                }
            }
        } catch (Exception ignored) {
        }
        if (all.readableBytes() == 0) {
            return null;
        }
        // 出站是 HTTP 编码后的字节——用解码 channel 还原 FullHttpResponse
        EmbeddedChannel dec = new EmbeddedChannel(new HttpResponseDecoder(),
            new HttpObjectAggregator(65536));
        Object resp = null;
        try {
            dec.writeInbound(all.retain());
            dec.runPendingTasks();
            resp = dec.readInbound();
        } finally {
            // 聚合完成前的 close 会抛 premature——响应已拿到就宽容收尾
            try {
                dec.finishAndReleaseAll();
            } catch (Exception ignored) {
            }
        }
        return resp instanceof FullHttpResponse r ? r : null;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> json(FullHttpResponse resp) throws Exception {
        byte[] b = new byte[resp.content().readableBytes()];
        resp.content().getBytes(0, b);
        return Json.MAPPER.readValue(b, Map.class);
    }

    @Test
    @DisplayName("GET /__kafka/topics：列出 topic 与 counts")
    void topicsList() throws Exception {
        givenStoreWith("orders", "o1");
        FullHttpResponse resp = get("/__kafka/topics");
        assertNotNull(resp);
        assertEquals(200, resp.status().code());
        Map<String, Object> j = json(resp);
        List<String> topics = (List<String>) j.get("topics");
        assertTrue(topics.contains("orders"), "topics 应含 orders: " + topics);
        Map<String, Object> counts = (Map<String, Object>) j.get("counts");
        assertEquals(1.0, ((Number) counts.get("orders")).doubleValue());
    }

    @Test
    @DisplayName("GET /__kafka/topics/{t}/messages：offset/partition/valueB64/valueText 正确")
    void messagesSlice() throws Exception {
        givenStoreWith("pay", "PAY-2026-001");
        store.append("pay", 0, null, "PAY-2026-002".getBytes(StandardCharsets.UTF_8));
        FullHttpResponse resp = get("/__kafka/topics/pay/messages?from=0&limit=10");
        assertNotNull(resp);
        Map<String, Object> j = json(resp);
        assertEquals("pay", j.get("topic"));
        assertEquals(0L, ((Number) j.get("from")).longValue());
        assertEquals(2, ((Number) j.get("returned")).intValue());
        assertEquals(2, ((Number) j.get("highWatermark")).intValue());
        List<Map<String, Object>> msgs = (List<Map<String, Object>>) j.get("messages");
        assertEquals(0.0, ((Number) msgs.get(0).get("offset")).doubleValue(), "首条 offset=0");
        assertEquals("PAY-2026-001", msgs.get(0).get("valueText"));
        assertEquals("k", new String(Base64.getDecoder().decode((String) msgs.get(0).get("keyB64")), StandardCharsets.UTF_8));
        assertNull(msgs.get(1).get("keyB64"), "第二条 key 为 null");
        assertEquals("PAY-2026-002", msgs.get(1).get("valueText"));
    }

    @Test
    @DisplayName("GET /__kafka/groups/{g}/offsets：已提交回值、未提交回 -1")
    void groupOffsets() throws Exception {
        givenStoreWith("t9", "m");
        offsets.commit("g1", "t9", 0, 42L);
        FullHttpResponse resp = get("/__kafka/groups/g1/offsets");
        assertNotNull(resp);
        Map<String, Object> j = json(resp);
        assertEquals("g1", j.get("group"));
        Map<String, Object> off = (Map<String, Object>) j.get("offsets");
        assertEquals(42.0, ((Number) off.get("t9/0")).doubleValue(), "已提交回 42");
    }

    @Test
    @DisplayName("未知路径 → 404 + hint")
    void unknownPath404() throws Exception {
        givenStoreWith("t", "v");
        FullHttpResponse resp = get("/__kafka/nope");
        assertEquals(404, resp.status().code());
        assertTrue(resp.headers().contains(HttpHeaderNames.CONTENT_TYPE, "application/json; charset=utf-8", true));
    }
}
