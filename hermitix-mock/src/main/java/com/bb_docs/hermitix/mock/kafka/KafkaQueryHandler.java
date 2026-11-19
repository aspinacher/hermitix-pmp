package com.bb_docs.hermitix.mock.server.kafka;

import com.bb_docs.hermitix.mock.server.base.Json;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.codec.http.QueryStringDecoder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Kafka 查询端点（M03c）：HTTP 读侧——「挡板到底收到了什么」的可验证通道。
 *
 * <p>形态评审结论：kafkaServer 是**协议层挡板（无 Groovy 引擎）**，脚本读 API 不可用；
 * 退而求其次给运维/联调一个 HTTP 查询端点（与 monitor 端口同理，不占协议端口）：
 * <ul>
 *   <li>{@code GET /__kafka/topics} —— 已注册 topic 列表与条数</li>
 *   <li>{@code GET /__kafka/topics/{topic}/messages?from=0&limit=100} —— 消息片
 *       （value 为**二进制安全**的 base64；同时给尽力 UTF-8 解码的 text 字段）</li>
 *   <li>{@code GET /__kafka/groups/{group}/offsets} —— 已提交偏移</li>
 * </ul>
 *
 * <p>监听端口 {@code hermitix.kafkaServer.queryPort}（缺省 19093 = 协议端口 +1）。
 */
class KafkaQueryHandler extends SimpleChannelInboundHandler<FullHttpRequest> {

    private static final Logger log = LoggerFactory.getLogger(KafkaQueryHandler.class);

    private final KafkaMessageStore store;
    private final KafkaOffsetStore offsets;

    KafkaQueryHandler(KafkaMessageStore store, KafkaOffsetStore offsets) {
        this.store = store;
        this.offsets = offsets;
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest req) {
        String path = new QueryStringDecoder(req.uri()).path();
        Map<String, Object> resp = new LinkedHashMap<>();
        HttpResponseStatus status = HttpResponseStatus.OK;

        if (path.equals("/__kafka/topics")) {
            resp.put("topics", store.topics());
            for (String t : store.topics()) {
                ((Map<String, Object>) resp.computeIfAbsent("counts", k -> new LinkedHashMap<>()))
                    .put(t, store.count(t));
            }
        } else if (path.startsWith("/__kafka/topics/") && path.endsWith("/messages")) {
            String topic = path.substring("/__kafka/topics/".length(),
                path.length() - "/messages".length());
            QueryStringDecoder q = new QueryStringDecoder(req.uri());
            long from = longParam(q, "from", 0);
            int limit = (int) longParam(q, "limit", 100);
            List<Map<String, Object>> msgs = new java.util.ArrayList<>();
            List<KafkaMessageStore.StoredMessage> slice = store.fetch(topic, from, limit);
            for (int i = 0; i < slice.size(); i++) {
                KafkaMessageStore.StoredMessage m = slice.get(i);
                Map<String, Object> jm = new LinkedHashMap<>();
                jm.put("offset", from + i);
                jm.put("partition", m.partition());
                jm.put("keyB64", m.key() != null ? Base64.getEncoder().encodeToString(m.key()) : null);
                jm.put("valueB64", Base64.getEncoder().encodeToString(m.value()));
                jm.put("valueText", new String(m.value(), StandardCharsets.UTF_8));
                msgs.add(jm);
            }
            resp.put("topic", topic);
            resp.put("from", from);
            resp.put("returned", msgs.size());
            resp.put("highWatermark", store.count(topic));
            resp.put("messages", msgs);
        } else if (path.startsWith("/__kafka/groups/") && path.endsWith("/offsets")) {
            String group = path.substring("/__kafka/groups/".length(),
                path.length() - "/offsets".length());
            Map<String, Object> off = new LinkedHashMap<>();
            for (String t : store.topics()) {
                off.put(t + "/0", offsets.fetch(group, t, 0));
            }
            resp.put("group", group);
            resp.put("offsets", off);   // -1 = 未提交
        } else {
            status = HttpResponseStatus.NOT_FOUND;
            resp.put("error", "未知查询路径: " + path);
            resp.put("hint", "GET /__kafka/topics | /__kafka/topics/{topic}/messages?from&limit | /__kafka/groups/{group}/offsets");
        }
        sendJson(ctx, status, resp);
    }

    private static long longParam(QueryStringDecoder q, String name, long def) {
        for (var e : q.parameters().entrySet()) {
            if (e.getKey().equals(name) && !e.getValue().isEmpty()) {
                try {
                    return Long.parseLong(e.getValue().get(0));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return def;
    }

    private void sendJson(ChannelHandlerContext ctx, HttpResponseStatus status, Object body) {
        byte[] bytes;
        try {
            bytes = Json.MAPPER.writeValueAsBytes(body);
        } catch (Exception e) {
            bytes = "{}".getBytes(StandardCharsets.UTF_8);
        }
        FullHttpResponse resp = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status,
            Unpooled.wrappedBuffer(bytes));
        resp.headers().set(HttpHeaderNames.CONTENT_TYPE, "application/json; charset=utf-8");
        resp.headers().set(HttpHeaderNames.CONTENT_LENGTH, bytes.length);
        ctx.writeAndFlush(resp).addListener(f -> ctx.close());
    }
}
