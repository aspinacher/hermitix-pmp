package com.bb_docs.hermitix.mock.server.mqtt;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MQTT 协议测试（M11）：手工构造 wire 字节（**不依赖任何 MQTT 客户端库**——离线约束）。
 * 钉住：varint 帧解包 / CONNACK / PUBLISH 扇出 / SUBSCRIBE·UNSUBSCRIBE / 通配符匹配 / 断开清理。
 */
class MqttProtocolTest {

    /** 组 CONNECT 帧（固定头 0x10 + 剩余长度 varint + 可变头 + payload）。 */
    private static byte[] connect(String clientId) {
        return connect(clientId, null, null);
    }

    /** CONNECT 带用户名/密码（flags bit7/bit6；payload 尾部 username → password）。 */
    private static byte[] connectAuth(String clientId, String user, String password) {
        ByteBuf b = Unpooled.buffer();
        b.writeByte(0x10);
        int remStart = b.writerIndex();
        b.writeByte(0);
        writeString(b, "MQTT");
        b.writeByte(4);                 // protocol level 4
        b.writeByte(2 | 0x80 | 0x40);   // clean session + username + password
        b.writeShort(30);               // keepalive
        writeString(b, clientId);
        writeString(b, user);
        byte[] pw = password.getBytes(StandardCharsets.UTF_8);
        b.writeShort(pw.length);
        b.writeBytes(pw);
        b.setByte(remStart, b.writerIndex() - remStart - 1);
        byte[] out = new byte[b.readableBytes()];
        b.getBytes(0, out);
        b.release();
        return out;
    }

    /** 鉴权启用态的 handler（user=demo/pw=secret）。 */
    private EmbeddedChannel authClient(String user, String password) {
        EmbeddedChannel ch = new EmbeddedChannel(new MqttFrameDecoder(),
            new MqttServerHandler(new MqttSubscriptionStore(), java.util.Map.of("demo", "secret")));
        ch.writeInbound(Unpooled.wrappedBuffer(connectAuth("auth-c", user, password)));
        ch.runPendingTasks();
        return ch;
    }

    @Test
    @DisplayName("鉴权：正确凭证 CONNACK rc=0；错密码 rc=4 且连接关闭")
    void authAcceptAndReject() {
        EmbeddedChannel ok = authClient("demo", "secret");
        ByteBuf ack = readNext(ok);
        assertNotNull(ack);
        assertEquals(0x20 & 0xFF, ack.readByte() & 0xFF, "CONNACK 固定头");
        ack.readByte();   // 剩余长度
        ack.readByte();   // session present
        assertEquals(0, ack.readByte(), "正确凭证 rc=0");
        ok.finishAndReleaseAll();

        EmbeddedChannel bad = authClient("demo", "wrong");
        ByteBuf rej = readNext(bad);
        assertNotNull(rej);
        rej.readByte();   // 固定头
        rej.readByte();   // 剩余长度
        rej.readByte();   // session present
        assertEquals(4, rej.readByte(), "错密码 rc=4");
        rej.release();
        bad.runPendingTasks();
        assertFalse(bad.isOpen(), "鉴权失败应关闭连接");
    }

    @Test
    @DisplayName("鉴权：未带凭证（无 username）也 rc=4 拒绝")
    void authRejectsMissingCredentials() {
        EmbeddedChannel ch = new EmbeddedChannel(new MqttFrameDecoder(),
            new MqttServerHandler(new MqttSubscriptionStore(), java.util.Map.of("demo", "secret")));
        ch.writeInbound(Unpooled.wrappedBuffer(connect("no-cred")));
        ByteBuf rej = readNext(ch);
        assertNotNull(rej);
        rej.readByte(); rej.readByte(); rej.readByte();
        assertEquals(4, rej.readByte(), "无凭证 rc=4");
        rej.release();
    }

    @Test
    @DisplayName("鉴权未配置（缺省）：带不带凭证都 rc=0（内网联调定位不变）")
    void noAuthConfigKeepsOpenAccess() {
        EmbeddedChannel ch = client();   // 未传 users
        ch.writeInbound(Unpooled.wrappedBuffer(connect("plain")));
        ByteBuf ack = readNext(ch);
        assertNotNull(ack);
        ack.readByte(); ack.readByte(); ack.readByte();
        assertEquals(0, ack.readByte(), "未配置鉴权 rc=0");
        ch.finishAndReleaseAll();
    }

    /** CONNECT 全参：willTopic 非空即置 will flag；payload 顺序 clientId → will topic → will message。 */
    private static byte[] connect(String clientId, String willTopic, String willMessage) {
        ByteBuf b = Unpooled.buffer();
        b.writeByte(0x10);
        int remStart = b.writerIndex();
        b.writeByte(0);                 // 剩余长度占位
        writeString(b, "MQTT");
        b.writeByte(4);                 // protocol level 4
        int flags = 2;                  // clean session
        if (willTopic != null) {
            flags |= 0x04;              // will flag（bit2）
        }
        b.writeByte(flags);
        b.writeShort(30);               // keepalive
        writeString(b, clientId);
        if (willTopic != null) {        // payload 规范顺序：clientId → will topic → will message
            writeString(b, willTopic);
            byte[] wm = willMessage == null ? new byte[0] : willMessage.getBytes(StandardCharsets.UTF_8);
            b.writeShort(wm.length);
            b.writeBytes(wm);
        }
        int remLen = b.writerIndex() - remStart - 1;
        b.setByte(remStart, remLen);    // 剩余长度 <128，单字节
        byte[] out = new byte[b.readableBytes()];
        b.getBytes(0, out);
        b.release();
        return out;
    }

    private static byte[] subscribe(int packetId, String... filters) {
        ByteBuf b = Unpooled.buffer();
        b.writeByte(0x82);
        int remStart = b.writerIndex();
        b.writeByte(0);
        b.writeShort(packetId);
        for (String f : filters) {
            writeString(b, f);
            b.writeByte(0);             // requested qos
        }
        b.setByte(remStart, b.writerIndex() - remStart - 1);
        byte[] out = new byte[b.readableBytes()];
        b.getBytes(0, out);
        b.release();
        return out;
    }

    private static byte[] unsubscribe(int packetId, String... filters) {
        ByteBuf b = Unpooled.buffer();
        b.writeByte(0xA2);
        int remStart = b.writerIndex();
        b.writeByte(0);
        b.writeShort(packetId);
        for (String f : filters) {
            writeString(b, f);
        }
        b.setByte(remStart, b.writerIndex() - remStart - 1);
        byte[] out = new byte[b.readableBytes()];
        b.getBytes(0, out);
        b.release();
        return out;
    }

    /** PUBLISH（QoS0）：0x30 + remLen + topic + payload。 */
    private static byte[] publish(String topic, String payload) {
        return publish(topic, payload, 0, 0);
    }

    /** PUBLISH（QoS n）：flags 的 bit 1-2 为 qos；payload = topic + [packetId(2) if qos>0] + body。 */
    private static byte[] publish(String topic, String payload, int qos, int packetId) {
        return publish(topic, payload, qos, packetId, false);
    }

    /** PUBLISH 全参：retain 置 flags bit0。 */
    private static byte[] publish(String topic, String payload, int qos, int packetId, boolean retain) {
        ByteBuf b = Unpooled.buffer();
        b.writeByte(0x30 | (qos << 1) | (retain ? 0x01 : 0));
        int remStart = b.writerIndex();
        b.writeByte(0);
        writeString(b, topic);
        if (qos > 0) {
            b.writeShort(packetId);
        }
        byte[] p = payload.getBytes(StandardCharsets.UTF_8);
        b.writeBytes(p);
        b.setByte(remStart, b.writerIndex() - remStart - 1);
        byte[] out = new byte[b.readableBytes()];
        b.getBytes(0, out);
        b.release();
        return out;
    }

    private static void writeString(ByteBuf b, String s) {
        byte[] sb = s.getBytes(StandardCharsets.UTF_8);
        b.writeShort(sb.length);
        b.writeBytes(sb);
    }

    private EmbeddedChannel client() {
        return client(new MqttSubscriptionStore());
    }

    /** 多连接共享同一订阅表（扇出的前提——真实场景 store 是进程单例）。 */
    private EmbeddedChannel client(MqttSubscriptionStore shared) {
        return new EmbeddedChannel(new MqttFrameDecoder(),
            new MqttServerHandler(shared));
    }

    private ByteBuf readNext(EmbeddedChannel ch) {
        Object o = ch.readOutbound();
        return o instanceof ByteBuf b ? b : null;
    }

    @Test
    @DisplayName("CONNECT → CONNACK（session present=0, rc=0）")
    void connectGetsConnack() {
        EmbeddedChannel ch = client();
        ch.writeInbound(Unpooled.wrappedBuffer(connect("c1")));
        ByteBuf out = readNext(ch);
        assertNotNull(out, "应回 CONNACK");
        assertEquals(0x20 & 0xFF, out.readByte() & 0xFF, "CONNACK 固定头");
        assertEquals(2, out.readByte(), "剩余长度=2");
        assertEquals(0, out.readByte(), "session present=0");
        assertEquals(0, out.readByte(), "return code=0");
    }

    @Test
    @DisplayName("PUBLISH 扇出：订阅者收到完整帧（固定头+topic+payload）")
    void publishFansOutToSubscriber() throws Exception {
        var store = new MqttSubscriptionStore();
        EmbeddedChannel sub = client(store);
        sub.writeInbound(Unpooled.wrappedBuffer(connect("sub")));
        readNext(sub);   // CONNACK
        sub.writeInbound(Unpooled.wrappedBuffer(subscribe(1, "sensors/t1")));
        ByteBuf suback = readNext(sub);
        assertNotNull(suback);
        assertEquals(0x90 & 0xFF, suback.readByte() & 0xFF, "SUBACK 固定头");
        suback.readByte();   // 剩余长度
        suback.release();

        // 另一条连接发布（共享订阅表）
        EmbeddedChannel pub = client(store);
        pub.writeInbound(Unpooled.wrappedBuffer(connect("pub")));
        readNext(pub);
        pub.writeInbound(Unpooled.wrappedBuffer(publish("sensors/t1", "24.5")));

        ByteBuf frame = readNext(sub);
        assertNotNull(frame, "订阅者应收到 PUBLISH");
        assertEquals(0x30 & 0xFF, frame.readByte() & 0xFF, "PUBLISH 固定头");
        int rem = frame.readByte();
        assertEquals(2 + 10 + 4, rem, "剩余长度 = topic 长度前缀 2 + sensors/t1(10) + 24.5(4)");
        int tLen = frame.readUnsignedShort();
        assertEquals("sensors/t1", frame.readCharSequence(tLen, StandardCharsets.UTF_8).toString());
        int pLen = frame.readableBytes();
        byte[] payload = new byte[pLen];
        frame.readBytes(payload);
        assertEquals("24.5", new String(payload, StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("通配符：`+` 单层 / `#` 多层匹配；字面不匹配")
    void wildcardsMatch() {
        assertTrue(MqttSubscriptionStore.topicMatches("sensors/+/temp", "sensors/a/temp"));
        assertFalse(MqttSubscriptionStore.topicMatches("sensors/+/temp", "sensors/a/b/temp"));
        assertTrue(MqttSubscriptionStore.topicMatches("sensors/#", "sensors/a/b"));
        assertTrue(MqttSubscriptionStore.topicMatches("#", "anything/goes/here"));
        assertFalse(MqttSubscriptionStore.topicMatches("sensors/a", "sensors/b"));
        assertTrue(MqttSubscriptionStore.topicMatches("sensors/a", "sensors/a"));
        assertFalse(MqttSubscriptionStore.topicMatches("+/b", "a/c/b"));
    }

    @Test
    @DisplayName("QoS1 发布：PUBACK（packetId 回显）+ 订阅者收到消息（两段响应）")
    void qos1PublishAckedAndDelivered() throws Exception {
        var store = new MqttSubscriptionStore();
        EmbeddedChannel sub = client(store);
        sub.writeInbound(Unpooled.wrappedBuffer(connect("s1")));
        readNext(sub);
        sub.writeInbound(Unpooled.wrappedBuffer(subscribe(1, "dev/t")));
        readNext(sub);

        EmbeddedChannel pub = client(store);
        pub.writeInbound(Unpooled.wrappedBuffer(connect("p1")));
        readNext(pub);
        pub.writeInbound(Unpooled.wrappedBuffer(publish("dev/t", "23.5", 1, 77)));

        // 发布者先得 PUBACK（0x40 + remLen 2 + packetId 77）
        ByteBuf ack = readNext(pub);
        assertNotNull(ack, "QoS1 应先回 PUBACK");
        assertEquals(0x40 & 0xFF, ack.readByte() & 0xFF, "PUBACK 固定头");
        assertEquals(2, ack.readByte(), "剩余长度=2");
        assertEquals(77, ack.readUnsignedShort(), "packetId 回显");

        // 订阅者同时收到 PUBLISH
        ByteBuf frame = readNext(sub);
        assertNotNull(frame, "QoS1 消息也应扇出给订阅者");
        assertEquals(0x30 & 0xFF, frame.readByte() & 0xFF, "订阅者侧按 QoS0 下发");
        int rem = frame.readByte();
        int tLen = frame.readUnsignedShort();
        assertEquals("dev/t", frame.readCharSequence(tLen, StandardCharsets.UTF_8).toString());
        int pLen = rem - 2 - tLen;
        byte[] payload = new byte[pLen];
        frame.readBytes(payload);
        assertEquals("23.5", new String(payload, StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("retain：置位发布后订阅该 topic ⇒ SUBACK 后立即补发保留消息")
    void retainDeliveredOnSubscribe() throws Exception {
        var store = new MqttSubscriptionStore();
        EmbeddedChannel pub = client(store);
        pub.writeInbound(Unpooled.wrappedBuffer(connect("p")));
        readNext(pub);
        pub.writeInbound(Unpooled.wrappedBuffer(publish("home/temp", "23.5", 0, 0, true)));
        readNext(pub);   // 无订阅者，无扇出——只留 retain

        // 新连接订阅（无人在线时发布，订阅后应补到最近一条）
        EmbeddedChannel sub = client(store);
        sub.writeInbound(Unpooled.wrappedBuffer(connect("s")));
        readNext(sub);
        sub.writeInbound(Unpooled.wrappedBuffer(subscribe(1, "home/temp")));
        ByteBuf suback = readNext(sub);
        assertNotNull(suback, "SUBACK 应先回");
        suback.release();

        String t = awaitText(sub, 3000);
        assertEquals("23.5", t, "订阅后应立即收到 retain 保留消息");
    }

    /** 轮询等一条 PUBLISH 帧的 payload 文本（跳过 SUBACK 等控制帧）。 */
    private String awaitText(EmbeddedChannel ch, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            ch.runPendingTasks();
            Object out = ch.readOutbound();
            if (out instanceof ByteBuf frame) {
                String t = publishPayload(frame);
                if (t != null) {
                    return t;
                }
                continue;
            }
            if (out != null) {
                io.netty.util.ReferenceCountUtil.release(out);
            }
            Thread.sleep(20);
        }
        return "<null>";
    }

    /** 从出站 ByteBuf 解 PUBLISH（0x3x）payload；非 PUBLISH 帧返回 null（调用方释放）。 */
    private static String publishPayload(ByteBuf frame) {
        try {
            if (frame.readableBytes() < 2 || (frame.getByte(0) & 0xF0) != 0x30) {
                frame.release();
                return null;
            }
            int i = 1;
            while ((frame.getByte(i) & 0x80) != 0) {
                i++;
            }
            int bodyStart = i + 1 + 2;                 // varint + topic 长度字段(2)
            int tLen = frame.getUnsignedShort(i + 1);
            int payloadStart = bodyStart + tLen;
            byte[] payload = new byte[frame.readableBytes() - payloadStart];
            frame.getBytes(payloadStart, payload);
            return new String(payload, StandardCharsets.UTF_8);
        } finally {
            frame.release();
        }
    }

    @Test
    @DisplayName("retain 清除：空 payload + retain ⇒ 再订阅不再收到")
    void retainEmptyPayloadClears() throws Exception {
        var store = new MqttSubscriptionStore();
        EmbeddedChannel pub = client(store);
        pub.writeInbound(Unpooled.wrappedBuffer(connect("p2")));
        readNext(pub);
        pub.writeInbound(Unpooled.wrappedBuffer(publish("home/door", "OPEN", 0, 0, true)));
        readNext(pub);
        pub.writeInbound(Unpooled.wrappedBuffer(publish("home/door", "", 0, 0, true)));
        readNext(pub);

        EmbeddedChannel sub = client(store);
        sub.writeInbound(Unpooled.wrappedBuffer(connect("s2")));
        readNext(sub);
        sub.writeInbound(Unpooled.wrappedBuffer(subscribe(1, "home/door")));
        ByteBuf suback = readNext(sub);
        assertNotNull(suback);
        suback.release();
        assertNull(readNext(sub), "清除后订阅不应再收到 retain");
    }

    @Test
    @DisplayName("retain 通配：`home/#` 订阅收到全部保留 topic 的补发")
    void retainWildcardMultiple() throws Exception {
        var store = new MqttSubscriptionStore();
        EmbeddedChannel pub = client(store);
        pub.writeInbound(Unpooled.wrappedBuffer(connect("p3")));
        readNext(pub);
        for (String t : List.of("home/a", "home/b")) {
            pub.writeInbound(Unpooled.wrappedBuffer(publish(t, "V-" + t, 0, 0, true)));
            readNext(pub);
        }

        EmbeddedChannel sub = client(store);
        sub.writeInbound(Unpooled.wrappedBuffer(connect("s3")));
        readNext(sub);
        sub.writeInbound(Unpooled.wrappedBuffer(subscribe(1, "home/#")));
        ByteBuf suback = readNext(sub);
        assertNotNull(suback);
        suback.release();

        String t1 = awaitText(sub, 3000);
        String t2 = awaitText(sub, 3000);
        assertEquals("V-home/a", t1, "第一条保留");
        assertEquals("V-home/b", t2, "第二条保留");
    }

    @Test
    @DisplayName("will：异常断开（无 DISCONNECT）⇒ 遗嘱下发给其他订阅者")
    void willPublishedOnAbnormalDisconnect() throws Exception {
        var store = new MqttSubscriptionStore();
        // 订阅者先在线
        EmbeddedChannel sub = client(store);
        sub.writeInbound(Unpooled.wrappedBuffer(connect("sub")));
        readNext(sub);
        sub.writeInbound(Unpooled.wrappedBuffer(subscribe(1, "device/lwt")));
        readNext(sub);

        // 发布者带 will 连接后**异常断开**（无 DISCONNECT）
        EmbeddedChannel pub = client(store);
        pub.writeInbound(Unpooled.wrappedBuffer(connect("pub", "device/lwt", "OFFLINE")));
        readNext(pub);
        pub.close();
        pub.runPendingTasks();

        String t = awaitText(sub, 3000);
        assertEquals("OFFLINE", t, "异常断开应下发 will 遗嘱");
    }

    @Test
    @DisplayName("will：正常 DISCONNECT 断开 ⇒ 不发遗嘱")
    void willNotPublishedOnCleanDisconnect() throws Exception {
        var store = new MqttSubscriptionStore();
        EmbeddedChannel sub = client(store);
        sub.writeInbound(Unpooled.wrappedBuffer(connect("sub2")));
        readNext(sub);
        sub.writeInbound(Unpooled.wrappedBuffer(subscribe(1, "d/lwt2")));
        readNext(sub);

        EmbeddedChannel pub = client(store);
        pub.writeInbound(Unpooled.wrappedBuffer(connect("pub2", "d/lwt2", "X")));
        readNext(pub);
        pub.writeInbound(Unpooled.wrappedBuffer(new byte[]{(byte) 0xE0, 0x00}));   // DISCONNECT
        pub.runPendingTasks();
        pub.close();
        pub.runPendingTasks();

        assertNull(readNext(sub), "优雅断开不应下发遗嘱");
    }

    @Test
    @DisplayName("will：无遗嘱连接断开 ⇒ 静默（不影响订阅者）")
    void disconnectWithoutWillIsSilent() throws Exception {
        var store = new MqttSubscriptionStore();
        EmbeddedChannel sub = client(store);
        sub.writeInbound(Unpooled.wrappedBuffer(connect("sub3")));
        readNext(sub);
        sub.writeInbound(Unpooled.wrappedBuffer(subscribe(1, "d/plain")));
        readNext(sub);

        EmbeddedChannel plain = client(store);
        plain.writeInbound(Unpooled.wrappedBuffer(connect("plain")));   // 无 will
        readNext(plain);
        plain.close();
        plain.runPendingTasks();

        assertNull(readNext(sub), "无遗嘱不应有任何下发");
    }

@Test
    @DisplayName("QoS2 握手：PUBLISH→PUBREC（不下发）→PUBREL→PUBCOMP+扇出")
    void qos2HandshakeDeliversOnPubRel() throws Exception {
        var store = new MqttSubscriptionStore();
        EmbeddedChannel sub = client(store);
        sub.writeInbound(Unpooled.wrappedBuffer(connect("s9")));
        readNext(sub);
        sub.writeInbound(Unpooled.wrappedBuffer(subscribe(1, "q2/t")));
        readNext(sub);

        EmbeddedChannel pub = client(store);
        pub.writeInbound(Unpooled.wrappedBuffer(connect("p9")));
        readNext(pub);
        pub.writeInbound(Unpooled.wrappedBuffer(publish("q2/t", "EXACTLY", 2, 33)));
        pub.runPendingTasks();

        // 第一段：PUBREC（0x50），订阅者**还收不到**
        ByteBuf rec = readNext(pub);
        assertNotNull(rec, "qos2 应先回 PUBREC");
        assertEquals(0x50 & 0xFF, rec.readByte() & 0xFF, "PUBREC 固定头");
        assertEquals(2, rec.readByte(), "剩余长度=2");
        assertEquals(33, rec.readUnsignedShort(), "packetId 回显");
        rec.release();
        assertNull(readNext(sub), "PUBREL 前不应下发（exactly-once 入站语义）");

        // 第二段：PUBREL(0x62) → PUBCOMP(0x70) + 扇出
        pub.writeInbound(Unpooled.wrappedBuffer(new byte[]{0x62, 2, 0, 33}));
        pub.runPendingTasks();
        ByteBuf comp = readNext(pub);
        assertNotNull(comp, "应回 PUBCOMP");
        assertEquals(0x70 & 0xFF, comp.readByte() & 0xFF, "PUBCOMP 固定头");
        assertEquals(2, comp.readByte(), "剩余长度=2");
        assertEquals(33, comp.readUnsignedShort(), "packetId 回显");
        comp.release();

        String t = awaitText(sub, 3000);
        assertEquals("EXACTLY", t, "PUBREL 后应下发");
    }

    @Test
    @DisplayName("Bootstrap store 单例：configurePipeline 两次 → 同一订阅表（跨连接扇出前提）")
    void bootstrapStoreIsSingleton() throws Exception {
        var bootstrap = new MqttServerBootstrap(0,
            new io.netty.channel.nio.NioEventLoopGroup(1),
            new io.netty.channel.nio.NioEventLoopGroup(1));
        EmbeddedChannel c1 = new EmbeddedChannel();
        EmbeddedChannel c2 = new EmbeddedChannel();
        try {
            bootstrap.configurePipeline(c1.pipeline());
            bootstrap.configurePipeline(c2.pipeline());
            MqttServerHandler h1 = c1.pipeline().get(MqttServerHandler.class);
            MqttServerHandler h2 = c2.pipeline().get(MqttServerHandler.class);
            assertNotNull(h1);
            assertNotNull(h2);
            // 两个 handler 的 subscriptions 必须同实例（反射取私有字段——同包校验单例）
            var f = MqttServerHandler.class.getDeclaredField("subscriptions");
            f.setAccessible(true);
            assertSame(f.get(h1), f.get(h2), "两条连接应共享同一订阅表");
        } finally {
            c1.finishAndReleaseAll();
            c2.finishAndReleaseAll();
        }
    }

    @Test
    @DisplayName("通配 PUBLISH：`sensors/#` 订阅者收到 sensors 任意层级消息")
    void wildcardPublishDelivered() throws Exception {
        var store = new MqttSubscriptionStore();
        EmbeddedChannel sub = client(store);
        sub.writeInbound(Unpooled.wrappedBuffer(connect("s1")));
        readNext(sub);
        sub.writeInbound(Unpooled.wrappedBuffer(subscribe(1, "plant/#")));
        readNext(sub);

        EmbeddedChannel pub = client(store);
        pub.writeInbound(Unpooled.wrappedBuffer(connect("p1")));
        readNext(pub);
        pub.writeInbound(Unpooled.wrappedBuffer(publish("plant/line3/temp", "41")));

        ByteBuf frame = readNext(sub);
        assertNotNull(frame, "# 订阅者应收到任意层级消息");
        assertTrue((frame.readByte() & 0xF0) == 0x30, "应为 PUBLISH");
    }

    @Test
    @DisplayName("UNSUBSCRIBE：取消后不再收到；SUBACK 带原 packetId")
    void unsubscribeStopsDelivery() throws Exception {
        var store = new MqttSubscriptionStore();
        EmbeddedChannel sub = client(store);
        sub.writeInbound(Unpooled.wrappedBuffer(connect("s2")));
        readNext(sub);
        sub.writeInbound(Unpooled.wrappedBuffer(subscribe(7, "t/x")));
        ByteBufferCheck(sub, 7);

        sub.writeInbound(Unpooled.wrappedBuffer(unsubscribe(8, "t/x")));
        ByteBuf unsub = readNext(sub);
        assertEquals(0xB0 & 0xFF, unsub.readByte() & 0xFF, "UNSUBACK 固定头");
        assertEquals(2, unsub.readByte(), "剩余长度=2");
        assertEquals(8, unsub.readUnsignedShort(), "packetId 回显");
        unsub.release();

        EmbeddedChannel pub = client();
        pub.writeInbound(Unpooled.wrappedBuffer(connect("p2")));
        readNext(pub);
        pub.writeInbound(Unpooled.wrappedBuffer(publish("t/x", "v")));
        assertNull(readNext(sub), "取消订阅后不应再收到");
    }

    private void ByteBufferCheck(EmbeddedChannel ch, int packetId) {
        ByteBuf suback = readNext(ch);
        assertNotNull(suback);
        assertEquals(0x90 & 0xFF, suback.readByte() & 0xFF, "SUBACK 固定头");
        suback.readByte();   // 剩余长度
        assertEquals(packetId, suback.readUnsignedShort(), "SUBACK 回显 packetId");
        suback.release();
    }

    @Test
    @DisplayName("PINGREQ → PINGRESP（0xD0 0x00）")
    void pingReqResp() {
        EmbeddedChannel ch = client();
        ch.writeInbound(Unpooled.wrappedBuffer(new byte[]{(byte) 0xC0, 0x00}));
        ByteBuf out = readNext(ch);
        assertNotNull(out);
        assertEquals(0xD0 & 0xFF, out.readByte() & 0xFF);
        assertEquals(0, out.readByte());
    }

    @Test
    @DisplayName("订阅表断连清理：断开后 filter 计数归零")
    void disconnectCleansSubscriptions() {
        var store = new MqttSubscriptionStore();
        EmbeddedChannel ch = new EmbeddedChannel(new MqttFrameDecoder(),
            new MqttServerHandler(store));
        ch.writeInbound(Unpooled.wrappedBuffer(connect("s3")));
        readNext(ch);
        ch.writeInbound(Unpooled.wrappedBuffer(subscribe(1, "a/b", "c/+")));
        readNext(ch);
        assertEquals(2, store.filterCount(), "两条 filter 已注册");
        ch.close();
        ch.runPendingTasks();
        assertEquals(0, store.filterCount(), "断连后 filter 应清零");
    }
}
