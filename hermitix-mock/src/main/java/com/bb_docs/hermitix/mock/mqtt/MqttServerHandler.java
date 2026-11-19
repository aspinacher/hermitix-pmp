package com.bb_docs.hermitix.mock.server.mqtt;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * MQTT 消息处理器（M11）：3.1.1 报文分发——CONNECT(1)/PUBLISH(3)/
 * SUBSCRIBE(8)/UNSUBSCRIBE(10)/PINGREQ(12)/DISCONNECT(14)。
 *
 * <p>语义边界（诚实记录）：**QoS0 only**（PUBLISH 断言 qos=0；qos>0 记告警并丢弃）——
 * PUBREC/PUBREL/PUBCOMP 握手机制不在最小集；retain / will / session 语义 minimal
 * （CONNACK 的 session present 恒 0）；无鉴权（内网联调定位）；内存订阅态（重启即空）。
 */
class MqttServerHandler extends SimpleChannelInboundHandler<ByteBuf> {

    private static final Logger log = LoggerFactory.getLogger(MqttServerHandler.class);

    private static final int CONNECT = 1;
    private static final int CONNACK = 2;
    private static final int PUBLISH = 3;
    /** M11 补齐：QoS1 发布确认。 */
    private static final int PUBACK = 4;
    /** M11 QoS2 握手：PUBREC(5)/PUBREL(6，固定头 flags 必须 0010)/PUBCOMP(7)。 */
    private static final int PUBREC = 5;
    private static final int PUBREL = 6;
    private static final int PUBCOMP = 7;
    private static final int SUBSCRIBE = 8;
    private static final int SUBACK = 9;
    private static final int UNSUBSCRIBE = 10;
    private static final int UNSUBACK = 11;
    private static final int PINGREQ = 12;
    private static final int PINGRESP = 13;
    private static final int DISCONNECT = 14;

    private final MqttSubscriptionStore subscriptions;
    /** 鉴权用户表（M11 鉴权）：user → password；null = 不鉴权（内网联调定位）。 */
    private final Map<String, String> authUsers;
    private volatile String clientId;

    /** QoS2 在途消息（packetId → topic+payload）：PUBLISH(PUBREC 后) 暂存、PUBREL 才扇出。 */
    private record Pending(String topic, byte[] payload) {
    }

    private final Map<Integer, Pending> pendingQos2 = new java.util.concurrent.ConcurrentHashMap<>();

    MqttServerHandler(MqttSubscriptionStore subscriptions) {
        this(subscriptions, null);
    }

    MqttServerHandler(MqttSubscriptionStore subscriptions, Map<String, String> authUsers) {
        this.subscriptions = subscriptions;
        this.authUsers = (authUsers == null || authUsers.isEmpty()) ? null : authUsers;
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, ByteBuf frame) {
        byte header = frame.getByte(0);
        int type = (header & 0xF0) >>> 4;
        int flags = header & 0x0F;
        switch (type) {
            case CONNECT -> onConnect(ctx, frame);
            case PUBLISH -> onPublish(ctx, frame, (flags & 0x06) >>> 1, (flags & 0x01) != 0);
            case PUBACK -> { /* 客户端 qos1 收确认；服务端不追踪，忽略 */ }
            case PUBREC -> { /* 我们不下发 qos2（SUBACK granted=0），客户端不会回此；忽略 */ }
            case PUBREL -> onPubRel(ctx, frame);
            case PUBCOMP -> { /* 同 PUBREC，忽略 */ }
            case SUBSCRIBE -> onSubscribe(ctx, frame);
            case UNSUBSCRIBE -> onUnsubscribe(ctx, frame);
            case PINGREQ -> ctx.writeAndFlush(singleByte(PINGRESP << 4));
            case DISCONNECT -> {
                log.info("MQTT DISCONNECT: {}", clientId);
                // MQTT 语义：优雅断开**不发**遗嘱——摘除后再关
                subscriptions.clearWill(ctx.channel());
                ctx.close();
            }
            default -> log.warn("未支持的 MQTT 报文类型: {}（QoS2 链 PUBREC/PUBREL/PUBCOMP 未实现）", type);
        }
    }

    /**
     * CONNECT → CONNACK；解析 clientId + **will** + **鉴权**（M11 鉴权补齐）。
     *
     * <p>flags：bit7 username、bit6 password、bit2 will。payload 规范顺序：
     * clientId → [will topic → will message] → [username → password]。
     *
     * <p>鉴权：authUsers 非空时必须带 username+password 且匹配，失败 CONNACK
     * **rc=4**（用户名/密码错）后关闭连接；**不发遗嘱**（连接未通过，登记的 will 摘除）。
     * authUsers 为空 = 不鉴权（内网联调定位，缺省行为不变）。
     */
    private void onConnect(ChannelHandlerContext ctx, ByteBuf frame) {
        frame.readByte();               // 固定头
        skipVarint(frame);              // 剩余长度
        readString(frame);              // protocol name（MQTT/MQIsdp）
        frame.readByte();               // protocol level
        int connectFlags = frame.readByte() & 0xFF;
        frame.skipBytes(2);             // keepalive
        boolean usernameFlag = (connectFlags >> 7 & 1) == 1;
        boolean passwordFlag = (connectFlags >> 6 & 1) == 1;
        // payload 规范顺序：clientId → will topic → will message → username → password
        clientId = readString(frame);
        if (clientId == null || clientId.isEmpty()) {
            clientId = "anon-" + ctx.channel().id().asShortText();
        }
        int willFlag = (connectFlags >> 2) & 1;
        if (willFlag == 1) {
            String willTopic = readString(frame);
            int willLen = frame.readUnsignedShort();
            byte[] willMsg = new byte[willLen];
            frame.readBytes(willMsg);
            subscriptions.setWill(ctx.channel(), willTopic, willMsg);
            log.info("MQTT will 登记: client={} topic={} len={}", clientId, willTopic, willLen);
        }
        String username = usernameFlag ? readString(frame) : null;
        String password = null;
        if (passwordFlag) {
            int pwLen = frame.readUnsignedShort();
            password = frame.readCharSequence(pwLen, StandardCharsets.UTF_8).toString();
        }

        // 鉴权（M11）：配置了用户表才启用；失败 rc=4 + 关连接（不发遗嘱）
        if (authUsers != null) {
            boolean ok = username != null && password != null
                && password.equals(authUsers.get(username));
            if (!ok) {
                log.warn("MQTT 鉴权失败: client={} username={}", clientId, username);
                connack(ctx, 4);
                subscriptions.clearWill(ctx.channel());   // 未通过的连接不发遗嘱
                ctx.close();
                return;
            }
            log.info("MQTT 鉴权通过: client={} username={}", clientId, username);
        }
        connack(ctx, 0);
        log.info("MQTT CONNACK: client={}", clientId);
    }

    /** CONNACK（session present 恒 0 + return code）。 */
    private void connack(ChannelHandlerContext ctx, int returnCode) {
        ByteBuf out = Unpooled.buffer();
        out.writeByte(CONNACK << 4);
        out.writeByte(2);               // 剩余长度
        out.writeByte(0);               // session present = 0
        out.writeByte(returnCode);
        ctx.writeAndFlush(out);
    }

    /**
     * PUBLISH：扇出给匹配订阅者（含发布者自己，若它也订阅）。
     *
     * <p>QoS1（M11 补齐）：先 PUBACK 回发布者（packetId 回显），再扇出——语义与
     * QoS0 同级（**at-most-once 扇出**：订阅者侧同样以 QoS0 下发，不缓存重传）。
     *
     * <p>QoS2（M11 补齐）：**完整握手**——PUBLISH 时暂存并回 PUBREC，收到 PUBREL
     * 才扇出并回 PUBCOMP（exactly-once 的入站语义：未收到 PUBREL 的消息不下发）。
     * 订阅者侧仍按 granted=0 下发（挡板不向订阅端发起 qos2）。
     *
     * <p>**RETAIN（M11 retain）**：flags bit0——置位时把本条留存（broker 级、跨连接存活）；
     * **空 payload + retain = 清除保留**（MQTT 规范语义）。保留消息在下一次**订阅该 filter**
     * 时立即补发（见 onSubscribe）。
     */
    private void onPublish(ChannelHandlerContext ctx, ByteBuf frame, int qos, boolean retain) {
        if (qos > 2) {
            log.warn("MQTT PUBLISH qos={} 非法（3-位字段最大 2，正常客户端不会发）", qos);
            return;
        }
        frame.readByte();               // 固定头
        skipVarint(frame);              // 剩余长度
        String topic = readString(frame);
        int packetId = -1;
        if (qos > 0) {
            packetId = frame.readUnsignedShort();
        }
        byte[] payload = new byte[frame.readableBytes()];
        frame.readBytes(payload);

        if (qos == 2) {
            // 暂存 + PUBREC；扇出推迟到 PUBREL（onPubRel）
            pendingQos2.put(packetId, new Pending(topic, payload));
            ByteBuf rec = Unpooled.buffer();
            rec.writeByte(PUBREC << 4);
            rec.writeByte(2);
            rec.writeShort(packetId);
            ctx.writeAndFlush(rec);
            log.info("MQTT PUBLISH(qos2) 暂存: topic={} len={} packetId={}", topic, payload.length, packetId);
            return;
        }
        if (qos == 1) {
            ByteBuf ack = Unpooled.buffer();
            ack.writeByte(PUBACK << 4);
            ack.writeByte(2);
            ack.writeShort(packetId);
            ctx.writeAndFlush(ack);
        }
        if (retain) {
            subscriptions.retain(topic, payload);
            if (qos == 0) {
                log.info("MQTT RETAIN: topic={} len={}{}", topic, payload.length,
                    payload.length == 0 ? "（清除）" : "");
            }
        }
        fanout(topic, payload);
        log.info("MQTT PUBLISH(qos{}): topic={} len={} 订阅者命中 {} retain={}", qos, topic, payload.length,
            subscriptions.match(topic).size(), retain);
    }

    /**
     * PUBREL（QoS2 第二段）：回 PUBCOMP + 释放暂存消息进扇出。
     * 固定头必须 0x62（flags=0010）——规范要求，宽松校验（只看 type 位）。
     */
    private void onPubRel(ChannelHandlerContext ctx, ByteBuf frame) {
        frame.readByte();               // 固定头
        skipVarint(frame);              // 剩余长度
        int packetId = frame.readUnsignedShort();
        ByteBuf comp = Unpooled.buffer();
        comp.writeByte(PUBCOMP << 4);
        comp.writeByte(2);
        comp.writeShort(packetId);
        ctx.writeAndFlush(comp);
        Pending p = pendingQos2.remove(packetId);
        if (p != null) {
            fanout(p.topic(), p.payload());
            log.info("MQTT PUBREL 释放: topic={} len={} packetId={}", p.topic(), p.payload().length, packetId);
        } else {
            log.warn("MQTT PUBREL 无对应在途消息（重复 REL 或未知 packetId）: {}", packetId);
        }
    }

    /** 扇出（QoS0/1 共用）：按订阅 filter 匹配，逐活跃连接下发 PUBLISH 帧副本。 */
    private void fanout(String topic, byte[] payload) {
        ByteBuf out = buildPublish(topic, payload);
        int delivered = 0;
        for (Channel ch : subscriptions.match(topic)) {
            if (ch.isActive()) {
                ch.writeAndFlush(out.retainedDuplicate());
                delivered++;
            }
        }
        out.release();
        if (delivered > 0) {
            log.info("MQTT 扇出: topic={} len={} 命中 {}", topic, payload.length, delivered);
        }
    }

    /** SUBSCRIBE → SUBACK：注册 filter，回 granted qos=0。 */
    private void onSubscribe(ChannelHandlerContext ctx, ByteBuf frame) {
        frame.readByte();
        skipVarint(frame);
        int packetId = frame.readUnsignedShort();
        List<String> filters = new ArrayList<>();
        while (frame.readableBytes() > 0) {
            filters.add(readString(frame));
            frame.readByte();              // requested qos（最小集固定回 0）
        }
        for (String f : filters) {
            subscriptions.subscribe(f, ctx.channel());
        }
        ByteBuf out = Unpooled.buffer();
        out.writeByte(SUBACK << 4);
        out.writeByte(2 + filters.size());
        out.writeShort(packetId);
        for (int i = 0; i < filters.size(); i++) {
            out.writeByte(0);              // granted qos = 0
        }
        ctx.writeAndFlush(out);
        // retain 语义（M11）：订阅成功后立即补发本 filter 命中的保留消息
        for (String f : filters) {
            for (var e : subscriptions.retainedFor(f).entrySet()) {
                ctx.writeAndFlush(buildPublish(e.getKey(), e.getValue()));
                log.info("MQTT retain 补发: client={} filter={} topic={} len={}",
                    clientId, f, e.getKey(), e.getValue().length);
            }
        }
        log.info("MQTT SUBSCRIBE: client={} filters={}", clientId, filters);
    }

    /** UNSUBSCRIBE → UNSUBACK。 */
    private void onUnsubscribe(ChannelHandlerContext ctx, ByteBuf frame) {
        frame.readByte();
        skipVarint(frame);
        int packetId = frame.readUnsignedShort();
        List<String> filters = new ArrayList<>();
        while (frame.readableBytes() > 0) {
            filters.add(readString(frame));
        }
        for (String f : filters) {
            subscriptions.unsubscribe(f, ctx.channel());
        }
        ByteBuf out = Unpooled.buffer();
        out.writeByte(UNSUBACK << 4);
        out.writeByte(2);
        out.writeShort(packetId);
        ctx.writeAndFlush(out);
        log.info("MQTT UNSUBSCRIBE: client={} filters={}", clientId, filters);
    }

    /** 组装 PUBLISH（QoS0、不 retain）。 */
    private static ByteBuf buildPublish(String topic, byte[] payload) {
        ByteBuf buf = Unpooled.buffer();
        buf.writeByte(PUBLISH << 4);
        byte[] tb = topic.getBytes(StandardCharsets.UTF_8);
        writeVarint(buf, 2 + tb.length + payload.length);
        buf.writeShort(tb.length);
        buf.writeBytes(tb);
        buf.writeBytes(payload);
        return buf;
    }

    private static ByteBuf singleByte(int typeAndFlags) {
        ByteBuf b = Unpooled.buffer();
        b.writeByte(typeAndFlags);
        b.writeByte(0);   // 剩余长度 = 0
        return b;
    }

    private static String readString(ByteBuf buf) {
        int len = buf.readUnsignedShort();
        return len > 0 ? buf.readCharSequence(len, StandardCharsets.UTF_8).toString() : "";
    }

    private static void skipVarint(ByteBuf buf) {
        byte digit;
        do {
            digit = buf.readByte();
        } while ((digit & 0x80) != 0);
    }

    private static void writeVarint(ByteBuf buf, int value) {
        do {
            byte digit = (byte) (value % 128);
            value /= 128;
            if (value > 0) {
                digit |= 0x80;
            }
            buf.writeByte(digit);
        } while (value > 0);
    }

    @Override
    public void channelInactive(ChannelHandlerContext ctx) {
        // **异常断开**（无 DISCONNECT）⇒ 发遗嘱（MQTT 规范语义：正常 DISCONNECT 不发）。
        // 顺序：先扇出（该连接还在订阅表外——把自己排除：will 只给*其他*订阅者），
        // 再摘订阅、再清理 will（takeWill 幂等）。
        Map.Entry<String, byte[]> will = subscriptions.takeWill(ctx.channel());
        if (will != null) {
            log.info("MQTT will 下发（异常断开）: client={} topic={}", clientId, will.getKey());
            fanoutExcluding(will.getKey(), will.getValue(), ctx.channel());
        }
        subscriptions.removeClient(ctx.channel());
        log.info("MQTT 连接断开: {}", clientId);
        ctx.fireChannelInactive();
    }

    /** 扇出但排除指定连接（will 路径：不给已断连接自己发）。 */
    private void fanoutExcluding(String topic, byte[] payload, Channel exclude) {
        ByteBuf out = buildPublish(topic, payload);
        for (Channel ch : subscriptions.match(topic)) {
            if (ch != exclude && ch.isActive()) {
                ch.writeAndFlush(out.retainedDuplicate());
            }
        }
        out.release();
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        log.warn("MQTT 连接异常，关闭: {} — {}", clientId, cause.toString());
        ctx.close();
    }
}
