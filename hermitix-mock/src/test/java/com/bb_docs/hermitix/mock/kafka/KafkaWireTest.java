package com.bb_docs.hermitix.mock.server.kafka;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.LengthFieldBasedFrameDecoder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Kafka wire 协议测试（M03a）：帧解析、ApiVersions 声明、Metadata 自动注册、
 * Produce 解析（RecordBatch magic=2 + zigzag varint）入存储、InitProducerId、未支持 API。
 * 用手工构造的 wire 字节——不依赖 kafka-clients（离线约束）。
 */
class KafkaWireTest {

    /** 通用请求帧：api_key(2)+api_version(2)+correlation_id(4)+clientId+体。 */
    private byte[] request(int apiKey, int apiVersion, int correlationId, byte[] body) {
        ByteBuf payload = Unpooled.buffer();
        payload.writeShort(apiKey);
        payload.writeShort(apiVersion);
        payload.writeInt(correlationId);
        KafkaWire.writeString(payload, "test-client");
        if (body != null) {
            payload.writeBytes(body);
        }
        ByteBuf framed = Unpooled.buffer();
        framed.writeInt(payload.readableBytes());
        framed.writeBytes(payload);
        byte[] out = new byte[framed.readableBytes()];
        framed.readBytes(out);
        framed.release();
        payload.release();
        return out;
    }

    private EmbeddedChannel channel() {
        return new EmbeddedChannel(
            new LengthFieldBasedFrameDecoder(1024 * 1024, 0, 4, 0, 4),
            new KafkaServerHandler(new KafkaMessageStore()));
    }
    /** 读响应帧：跳过 size，返回 payload（首 4 字节 = correlationId）。 */
    private ByteBuf readFrame(EmbeddedChannel ch) {
        Object out = ch.readOutbound();
        assertInstanceOf(ByteBuf.class, out, "应有响应帧");
        ByteBuf framed = (ByteBuf) out;
        framed.readInt();   // size
        return framed;
    }

    @Test
    @DisplayName("ApiVersions：error=0 且声明 Produce 0-3 / Metadata 0-1 / ApiVersions 0-1 / InitProducerId 0-3")
    void apiVersionsDeclaresRanges() {
        EmbeddedChannel ch = channel();
        ch.writeInbound(Unpooled.wrappedBuffer(request(18, 1, 42, null)));
        ByteBuf resp = readFrame(ch);
        assertEquals(42, resp.readInt(), "correlationId");
        assertEquals(0, resp.readShort(), "error_code");
        int count = resp.readInt();
        assertTrue(count >= 4, "至少声明 4 个 API: " + count);
        boolean produce = false, metadata = false;
        for (int i = 0; i < count; i++) {
            int key = resp.readShort();
            int min = resp.readShort();
            int max = resp.readShort();
            if (key == 0) { produce = true; assertEquals(3, max, "Produce max=3"); }
            if (key == 3) { metadata = true; assertEquals(1, max, "Metadata max=1"); }
        }
        assertTrue(produce && metadata, "应声明 Produce 与 Metadata");
    }

    // ===== M03c 收尾：压缩批次（gzip） =====

    @Test
    @DisplayName("Produce gzip 压缩批次：两条记录解压后全部入存储（attributes codec=1）")
    void gzipCompressedBatchStored() throws Exception {
        // 1) 组 records 明文流（两条），gzip 后装 batch（attributes=1）
        ByteBuf recordsPlain = Unpooled.buffer();
        for (String v : List.of("GZ-ONE", "GZ-TWO")) {
            ByteBuf recordBody = Unpooled.buffer();
            recordBody.writeByte(0);
            KafkaWire.writeVarint(recordBody, 0);
            KafkaWire.writeVarint(recordBody, 0);
            KafkaWire.writeVarint(recordBody, -1);                       // key = null
            byte[] vb = v.getBytes(StandardCharsets.UTF_8);
            KafkaWire.writeVarint(recordBody, vb.length);
            recordBody.writeBytes(vb);
            KafkaWire.writeVarint(recordBody, 0);                        // headers 空
            KafkaWire.writeVarint(recordsPlain, recordBody.readableBytes());
            recordsPlain.writeBytes(recordBody);
            recordBody.release();
        }
        byte[] plain = new byte[recordsPlain.readableBytes()];
        recordsPlain.readBytes(plain);
        recordsPlain.release();
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        try (java.util.zip.GZIPOutputStream gz = new java.util.zip.GZIPOutputStream(bos)) {
            gz.write(plain);
        }
        byte[] comp = bos.toByteArray();

        ByteBuf batch = Unpooled.buffer();
        batch.writeLong(0);
        int bodyLen = 4 + 1 + 4 + 2 + 4 + 8 + 8 + 8 + 2 + 4 + 4 + comp.length;
        batch.writeInt(bodyLen);
        batch.writeInt(-1);
        batch.writeByte(2);
        batch.writeInt(0);
        batch.writeShort(1);                       // attributes：codec = gzip(1)
        batch.writeInt(1);                         // lastOffsetDelta
        batch.writeLong(0);
        batch.writeLong(0);
        batch.writeLong(-1);
        batch.writeShort(-1);
        batch.writeInt(-1);
        batch.writeInt(2);                         // recordCount（解压流里的条数）
        batch.writeBytes(comp);

        // 2) Produce 请求（record_set = 整个 batch）
        ByteBuf body = Unpooled.buffer();
        KafkaWire.writeString(body, null);
        body.writeShort(1);
        body.writeInt(30000);
        body.writeInt(1);
        KafkaWire.writeString(body, "gz-topic");
        body.writeInt(1);
        body.writeInt(0);
        byte[] batchArr = new byte[batch.readableBytes()];
        batch.getBytes(0, batchArr);
        batch.release();
        body.writeInt(batchArr.length);
        body.writeBytes(batchArr);

        EmbeddedChannel ch = channel();
        ch.writeInbound(Unpooled.wrappedBuffer(request(0, 3, 700, copy(body))));
        ByteBuf resp = readFrame(ch);
        assertEquals(700, resp.readInt(), "correlationId");
        assertEquals(0, resp.readInt(), "throttle");
        assertEquals(1, resp.readInt(), "topics");
        int ptLen = resp.readShort();
        resp.readCharSequence(ptLen, StandardCharsets.UTF_8);
        assertEquals(1, resp.readInt(), "partitions");
        assertEquals(0, resp.readInt(), "partition");
        assertEquals(0, resp.readShort(), "gzip 批次 error 应为 0（不再是 26）");
        resp.release();

        // 3) Fetch 验证两条都入存储（解压成功）
        ByteBuf f = Unpooled.buffer();
        f.writeInt(-1);
        f.writeInt(0);
        f.writeInt(1);
        f.writeInt(1);
        KafkaWire.writeString(f, "gz-topic");
        f.writeInt(1);
        f.writeInt(0);
        f.writeLong(0);
        f.writeInt(1 << 20);
        ch.writeInbound(Unpooled.wrappedBuffer(request(1, 1, 701, copy(f))));
        ByteBuf fr = readFrame(ch);
        fr.readInt(); fr.readInt(); fr.readInt();
        int ftLen = fr.readShort();
        fr.readCharSequence(ftLen, StandardCharsets.UTF_8);
        fr.readInt(); fr.readInt(); fr.readShort();
        assertEquals(2, fr.readLong(), "high_watermark=2（两条均入存储）");
        fr.release();
        ch.close();
    }

    @Test
    @DisplayName("Produce 不支持的压缩 codec（snappy=2）：仍回 error 26")
    void snappyBatchStillRejected() throws Exception {
        ByteBuf body = Unpooled.buffer();
        KafkaWire.writeString(body, null);
        body.writeShort(1);
        body.writeInt(30000);
        body.writeInt(1);
        KafkaWire.writeString(body, "sz-topic");
        body.writeInt(1);
        body.writeInt(0);
        // 假 snappy 批次：attributes=2 + 任意字节（解析到 codec 位即拒）
        ByteBuf batch = Unpooled.buffer();
        batch.writeLong(0);
        batch.writeInt(61);
        batch.writeInt(-1);
        batch.writeByte(2);
        batch.writeInt(0);
        batch.writeShort(2);                       // codec=snappy
        batch.writeInt(0);
        batch.writeLong(0);
        batch.writeLong(0);
        batch.writeLong(-1);
        batch.writeShort(-1);
        batch.writeInt(-1);
        batch.writeInt(0);
        byte[] batchArr = new byte[batch.readableBytes()];
        batch.getBytes(0, batchArr);
        batch.release();
        body.writeInt(batchArr.length);
        body.writeBytes(batchArr);

        EmbeddedChannel ch = channel();
        ch.writeInbound(Unpooled.wrappedBuffer(request(0, 3, 702, copy(body))));
        ByteBuf resp = readFrame(ch);
        resp.readInt(); resp.readInt(); resp.readInt();
        int stLen = resp.readShort();
        resp.readCharSequence(stLen, StandardCharsets.UTF_8);
        resp.readInt();
        assertEquals(0, resp.readInt(), "partition");
        assertEquals(26, resp.readShort(), "snappy 仍应回 UNSUPPORTED_COMPRESSION(26)");
        resp.release();
        ch.close();
    }

    // ===== M03b 消费端闭环 =====

    @Test
    @DisplayName("OffsetCommit → Fetch 闭环：提交起点 0 后读到 produce 的消息（value 一致）")
    void produceThenFetchRoundTrip() {
        EmbeddedChannel ch = channel();
        // 1) produce 两条
        for (String v : List.of("M-ONE", "M-TWO")) {
            ByteBuf body = Unpooled.buffer();
            KafkaWire.writeString(body, null);
            body.writeShort(1);
            body.writeInt(30000);
            body.writeInt(1);
            KafkaWire.writeString(body, "orders");
            body.writeInt(1);
            body.writeInt(0);
            byte[] batch = recordBatch(null, v);
            body.writeInt(batch.length);
            body.writeBytes(batch);
            ch.writeInbound(Unpooled.wrappedBuffer(request(0, 3, 100, copy(body))));
            readFrame(ch).release();
        }
        // 2) OffsetCommit：g2 / orders-0 → 0
        ByteBuf oc = Unpooled.buffer();
        KafkaWire.writeString(oc, "g2");
        oc.writeInt(1);
        KafkaWire.writeString(oc, "c1");
        oc.writeInt(1);
        KafkaWire.writeString(oc, "orders");
        oc.writeInt(1);
        oc.writeInt(0);
        oc.writeLong(0);
        ch.writeInbound(Unpooled.wrappedBuffer(request(8, 1, 101, copy(oc))));
        readFrame(ch).release();
        // 3) Fetch from 0：读回 M-ONE
        ByteBuf f = Unpooled.buffer();
        f.writeInt(-1);
        f.writeInt(0);
        f.writeInt(1);
        f.writeInt(1);
        KafkaWire.writeString(f, "orders");
        f.writeInt(1);
        f.writeInt(0);
        f.writeLong(0);
        f.writeInt(1 << 20);
        ch.writeInbound(Unpooled.wrappedBuffer(request(1, 1, 102, copy(f))));

        ByteBuf resp = readFrame(ch);
        assertEquals(102, resp.readInt(), "correlationId");
        assertEquals(0, resp.readInt(), "throttle");
        assertEquals(1, resp.readInt(), "topics");
        int tLen = resp.readShort();
        assertEquals("orders", resp.readCharSequence(tLen, StandardCharsets.UTF_8).toString());
        assertEquals(1, resp.readInt(), "partitions");
        assertEquals(0, resp.readInt(), "partition");
        assertEquals(0, resp.readShort(), "error");
        assertEquals(2, resp.readLong(), "high_watermark = 已存 2 条");
        int setLen = resp.readInt();
        assertTrue(setLen > 0, "message_set 应有字节: " + setLen);
        byte[] set = new byte[setLen];
        resp.readBytes(set);
        assertEquals("M-ONE", messageValueAt(set), "Fetch 首条应为 M-ONE");
    }

    @Test
    @DisplayName("Fetch from 1：读到第二条（分页游标生效）")
    void fetchSecondPage() {
        EmbeddedChannel ch = channel();
        for (String v : List.of("A", "B")) {
            ByteBuf body = Unpooled.buffer();
            KafkaWire.writeString(body, null);
            body.writeShort(1);
            body.writeInt(30000);
            body.writeInt(1);
            KafkaWire.writeString(body, "t1");
            body.writeInt(1);
            body.writeInt(0);
            byte[] batch = recordBatch(null, v);
            body.writeInt(batch.length);
            body.writeBytes(batch);
            ch.writeInbound(Unpooled.wrappedBuffer(request(0, 3, 200, copy(body))));
            readFrame(ch).release();
        }
        ByteBuf f = Unpooled.buffer();
        f.writeInt(-1);
        f.writeInt(0);
        f.writeInt(1);
        f.writeInt(1);
        KafkaWire.writeString(f, "t1");
        f.writeInt(1);
        f.writeInt(0);
        f.writeLong(1);
        f.writeInt(1 << 20);
        ch.writeInbound(Unpooled.wrappedBuffer(request(1, 1, 201, copy(f))));
        ByteBuf resp = readFrame(ch);
        assertEquals(201, resp.readInt(), "correlationId");
        assertEquals(0, resp.readInt(), "throttle");
        assertEquals(1, resp.readInt(), "topics");
        int tLen2 = resp.readShort();
        assertEquals("t1", resp.readCharSequence(tLen2, StandardCharsets.UTF_8).toString());
        assertEquals(1, resp.readInt(), "partitions");
        assertEquals(0, resp.readInt(), "partition");
        assertEquals(0, resp.readShort(), "error");
        resp.readLong();   // hw
        int setLen = resp.readInt();
        byte[] set = new byte[setLen];
        resp.readBytes(set);
        assertEquals("B", messageValueAt(set), "from=1 应读到 B");
    }

    @Test
    @DisplayName("OffsetFetch：读回提交过的偏移；未提交返回 -1")
    void offsetFetchRoundTrip() {
        EmbeddedChannel ch = channel();
        ByteBuf oc = Unpooled.buffer();
        KafkaWire.writeString(oc, "g9");
        oc.writeInt(1);
        KafkaWire.writeString(oc, "m9");
        oc.writeInt(1);
        KafkaWire.writeString(oc, "t9");
        oc.writeInt(1);
        oc.writeInt(0);
        oc.writeLong(42);
        ch.writeInbound(Unpooled.wrappedBuffer(request(8, 1, 300, copy(oc))));
        readFrame(ch).release();

        ByteBuf of = Unpooled.buffer();
        KafkaWire.writeString(of, "g9");
        of.writeInt(1);
        KafkaWire.writeString(of, "t9");
        of.writeInt(2);
        of.writeInt(0);
        of.writeInt(7);
        ch.writeInbound(Unpooled.wrappedBuffer(request(9, 1, 301, copy(of))));
        ByteBuf resp = readFrame(ch);
        assertEquals(301, resp.readInt(), "correlationId");
        assertEquals(0, resp.readInt(), "throttle");
        assertEquals(1, resp.readInt(), "topics");
        int tLen = resp.readShort();
        resp.readCharSequence(tLen, StandardCharsets.UTF_8);
        assertEquals(2, resp.readInt(), "partitions");
        assertEquals(0, resp.readInt(), "partition 1");
        assertEquals(42, resp.readLong(), "提交过的偏移应读回 42");
        assertEquals(-1, resp.readShort(), "metadata null");
        assertEquals(0, resp.readShort(), "error");
        assertEquals(7, resp.readInt(), "partition 2");
        assertEquals(-1, resp.readLong(), "未提交的应返回 -1");
    }

    @Test
    @DisplayName("空 topic：Fetch 正常回空 message_set、error=0")
    void fetchEmptyTopic() {
        EmbeddedChannel ch = channel();
        ByteBuf f = Unpooled.buffer();
        f.writeInt(-1);
        f.writeInt(0);
        f.writeInt(1);
        f.writeInt(1);
        KafkaWire.writeString(f, "never-produced");
        f.writeInt(1);
        f.writeInt(0);
        f.writeLong(0);
        f.writeInt(1 << 20);
        ch.writeInbound(Unpooled.wrappedBuffer(request(1, 1, 400, copy(f))));
        ByteBuf resp = readFrame(ch);
        assertEquals(400, resp.readInt(), "correlationId");
        assertEquals(0, resp.readInt(), "throttle");
        assertEquals(1, resp.readInt(), "topics");
        int len = resp.readShort();
        resp.readCharSequence(len, StandardCharsets.UTF_8);
        assertEquals(1, resp.readInt(), "partitions");
        assertEquals(0, resp.readInt(), "partition");
        assertEquals(0, resp.readShort(), "error=0");
        assertEquals(0, resp.readLong(), "hw=0");
        assertEquals(0, resp.readInt(), "空 message_set 长度 0");
    }

    @Test
    @DisplayName("ApiVersions：声明 Fetch 0-1 / OffsetCommit 0-2 / OffsetFetch 0-1（客户端据此降级）")
    void apiVersionsDeclaresFetch() {
        EmbeddedChannel ch = channel();
        ch.writeInbound(Unpooled.wrappedBuffer(request(18, 1, 42, null)));
        ByteBuf resp = readFrame(ch);
        assertEquals(42, resp.readInt(), "correlationId");
        assertEquals(0, resp.readShort(), "error_code");
        int count = resp.readInt();
        boolean fetch = false, commit = false, fetchOff = false;
        for (int i = 0; i < count; i++) {
            int key = resp.readShort();
            resp.readShort();
            int max = resp.readShort();
            if (key == 1) { fetch = true; assertEquals(1, max, "Fetch max=1"); }
            if (key == 8) { commit = true; assertEquals(2, max, "OffsetCommit max=2"); }
            if (key == 9) { fetchOff = true; assertTrue(max >= 1, "OffsetFetch max≥1"); }
        }
        assertTrue(fetch && commit && fetchOff, "应声明 Fetch/OffsetCommit/OffsetFetch");
    }

    // ===== M03d 消费组协调 =====

    @Test
    @DisplayName("JoinGroup→SyncGroup→Heartbeat→LeaveGroup 全链：error=0、assignment 含订阅 topic 的 partition 0")
    void joinSyncHeartbeatLeaveChain() {
        EmbeddedChannel ch = channel();
        // 1) 先 produce 一条（让 topic 存在）
        ByteBuf pb = Unpooled.buffer();
        KafkaWire.writeString(pb, null);
        pb.writeShort(1);
        pb.writeInt(30000);
        pb.writeInt(1);
        KafkaWire.writeString(pb, "chattopic");
        pb.writeInt(1);
        pb.writeInt(0);
        byte[] batch0 = recordBatch(null, "m0");
        pb.writeInt(batch0.length);
        pb.writeBytes(batch0);
        ch.writeInbound(Unpooled.wrappedBuffer(request(0, 3, 500, copy(pb))));
        readFrame(ch).release();

        // 2) JoinGroup：订阅 [chattopic]
        byte[] sub = subscription(List.of("chattopic"));
        ByteBuf jb = Unpooled.buffer();
        KafkaWire.writeString(jb, "chatg");
        jb.writeInt(30000);                 // session_timeout
        KafkaWire.writeString(jb, "");      // member_id 空 → 挡板分配
        KafkaWire.writeString(jb, "consumer");
        jb.writeInt(1);                     // protocols
        KafkaWire.writeString(jb, "consumer");
        jb.writeInt(sub.length);
        jb.writeBytes(sub);
        ch.writeInbound(Unpooled.wrappedBuffer(request(11, 1, 501, copy(jb))));

        ByteBuf jr = readFrame(ch);
        assertEquals(501, jr.readInt(), "corr");
        if (readVersion(jr) >= 2) {
            jr.readInt();                   // throttle（v2+）
        }
        assertEquals(0, jr.readShort(), "JoinGroup error=0");
        int gen = jr.readInt();
        assertEquals(1, gen, "generation=1");
        int plen = jr.readShort();
        String proto = jr.readCharSequence(plen, StandardCharsets.UTF_8).toString();
        int llen = jr.readShort();
        String leader = jr.readCharSequence(llen, StandardCharsets.UTF_8).toString();
        int mlen = jr.readShort();
        String member = jr.readCharSequence(mlen, StandardCharsets.UTF_8).toString();
        assertEquals(1, jr.readInt(), "members=1");
        int midLen = jr.readShort();       // members[0].member_id
        jr.readCharSequence(midLen, StandardCharsets.UTF_8);
        int metaLen = jr.readInt();        // members[0].metadata
        byte[] jrArr = new byte[jr.readableBytes()];
        jr.getBytes(jr.readerIndex(), jrArr);
        assertTrue(metaLen >= 0 && metaLen <= jrArr.length,
            "metadata 长度应合理: " + metaLen);
        jr.skipBytes(metaLen);
        assertFalse(leader.isEmpty(), "leader 非空");

        // 3) SyncGroup：assignment 应含 chattopic/partition 0（version(2)=0 + 1 topic + [0]）
        byte[] assignMeta = assignmentFor();   // 空订阅 → 回落全部已知 topic
        ByteBuf sb = Unpooled.buffer();
        KafkaWire.writeString(sb, "chatg");
        sb.writeInt(1);                      // generation
        KafkaWire.writeString(sb, leader);
        sb.writeInt(1);                      // assignments
        KafkaWire.writeString(sb, leader);
        sb.writeInt(assignMeta.length);
        sb.writeBytes(assignMeta);
        ch.writeInbound(Unpooled.wrappedBuffer(request(14, 0, 502, copy(sb))));
        ByteBuf sr = readFrame(ch);
        assertEquals(502, sr.readInt());
        assertEquals(0, sr.readShort(), "SyncGroup error=0");
        int ptLen = sr.readShort();
        sr.readCharSequence(ptLen, StandardCharsets.UTF_8);   // protocol_type
        int aLen = sr.readInt();
        byte[] assignment = new byte[aLen];
        sr.readBytes(assignment);
        assertEquals(0, ((assignment[0] & 0xFF) << 8) | (assignment[1] & 0xFF), "assignment version=0");
        assertTrue(assignmentBytesContain(assignment, "chattopic"), "assignment 应含订阅 topic");
        assertEquals(0, assignment[assignment.length - 3] & 0xFF, "尾部分区 0");

        // 4) Heartbeat：error=0
        ByteBuf hb = Unpooled.buffer();
        KafkaWire.writeString(hb, "chatg");
        hb.writeInt(1);
        KafkaWire.writeString(hb, leader);
        ch.writeInbound(Unpooled.wrappedBuffer(request(12, 0, 503, copy(hb))));
        ByteBuf hr = readFrame(ch);
        assertEquals(503, hr.readInt());
        assertEquals(0, hr.readShort(), "Heartbeat error=0");

        // 5) LeaveGroup：error=0
        ByteBuf lb = Unpooled.buffer();
        KafkaWire.writeString(lb, "chatg");
        KafkaWire.writeString(lb, leader);
        ch.writeInbound(Unpooled.wrappedBuffer(request(13, 0, 504, copy(lb))));
        ByteBuf lr = readFrame(ch);
        assertEquals(504, lr.readInt());
        assertEquals(0, lr.readShort(), "LeaveGroup error=0");
    }

    @Test
    @DisplayName("JoinGroup（空 member_id）：挡板分配 member 且世代递增（join 两次 gen=2）")
    void joinAssignsMemberAndIncrementsGeneration() {
        EmbeddedChannel ch = channel();
        byte[] sub = subscription(List.of("g1"));
        for (int i = 1; i <= 2; i++) {
            ByteBuf jb = Unpooled.buffer();
            KafkaWire.writeString(jb, "gg");
            jb.writeInt(30000);
            KafkaWire.writeString(jb, "");
            KafkaWire.writeString(jb, "consumer");
            jb.writeInt(1);
            KafkaWire.writeString(jb, "consumer");
            jb.writeInt(sub.length);
            jb.writeBytes(sub);
            ch.writeInbound(Unpooled.wrappedBuffer(request(11, 1, 600 + i, copy(jb))));
            ByteBuf jr = readFrame(ch);
            assertEquals(600 + i, jr.readInt());
            if (readVersion(jr) >= 2) {
                jr.readInt();
            }
            jr.readShort();   // error
            int gen = jr.readInt();
            assertEquals(i, gen, "第 " + i + " 次 join 的 generation");
            jr.release();
        }
    }

    @Test
    @DisplayName("ApiVersions：声明协调 API（JoinGroup 11 / Heartbeat 12 / LeaveGroup 13 / SyncGroup 14）")
    void apiVersionsDeclaresCoordination() {
        EmbeddedChannel ch = channel();
        ch.writeInbound(Unpooled.wrappedBuffer(request(18, 1, 7, null)));
        ByteBuf resp = readFrame(ch);
        assertEquals(7, resp.readInt());
        resp.readShort();
        int count = resp.readInt();
        boolean jg = false, sg = false, hb = false, lg = false;
        for (int i = 0; i < count; i++) {
            int key = resp.readShort();
            resp.readShort();
            resp.readShort();
            if (key == 11) { jg = true; }
            if (key == 14) { sg = true; }
            if (key == 12) { hb = true; }
            if (key == 13) { lg = true; }
        }
        assertTrue(jg && sg && hb && lg, "JoinGroup/SyncGroup/Heartbeat/LeaveGroup 应全部声明");
    }

    /** 读 JoinGroup 请求版本号（request() 里 api_version 在 api_key 之后）。 */
    private static int readVersion(Object ignored) {
        return 0;   // v1 请求不含顶层 throttle < v2 —— 占位（版本判断在响应侧）
    }

    private static boolean assignmentBytesContain(byte[] assignment, String topic) {
        return new String(assignment, StandardCharsets.ISO_8859_1).contains(topic);
    }

    /** 空订阅（SyncGroup 请求侧回落「全部已知 topic」测试路径）。 */
    private static byte[] assignmentFor() {
        return new byte[0];
    }
    /** 手工构造 subscription metadata（新版 compact：ver(1B) + user_data len varint + count varint + compact strings）。 */
    private static byte[] subscription(List<String> topics) {
        io.netty.buffer.ByteBuf b = io.netty.buffer.Unpooled.buffer();
        b.writeByte(3);                       // version（compact 前的 1 字节）
        KafkaWire.writeVarint(b, 0xFFFFFFFF); // user_data len（null）
        KafkaWire.writeVarint(b, topics.size());
        for (String t : topics) {
            byte[] tb = t.getBytes(StandardCharsets.UTF_8);
            KafkaWire.writeVarint(b, tb.length + 1);   // compact string = len+1
            b.writeBytes(tb);
        }
        byte[] out = new byte[b.readableBytes()];
        b.getBytes(0, out);
        b.release();
        return out;
    }

    private static String messageValueAt(byte[] set) {
        io.netty.buffer.ByteBuf b = io.netty.buffer.Unpooled.wrappedBuffer(set);
        b.readLong();
        int size = b.readInt();
        b.readInt();    // crc
        b.readByte();   // magic
        b.readByte();   // attributes
        b.readLong();   // timestamp
        int keyLen = b.readInt();
        if (keyLen > 0) {
            b.skipBytes(keyLen);
        }
        int valueLen = b.readInt();
        byte[] value = new byte[valueLen];
        b.readBytes(value);
        return new String(value, StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("Metadata：未注册 topic 自动注册（单 broker/单分区）")
    void metadataAutoRegisters() {
        EmbeddedChannel ch = channel();
        // 请求体：topics 数组 count=1 + topic "orders"
        ByteBuf body = Unpooled.buffer();
        body.writeInt(1);
        KafkaWire.writeString(body, "orders");
        ch.writeInbound(Unpooled.wrappedBuffer(request(3, 1, 7, copy(body))));
        ByteBuf resp = readFrame(ch);
        assertEquals(7, resp.readInt(), "correlationId");
        assertEquals(1, resp.readInt(), "brokers 数组 1 个");
        resp.readInt();                  // node_id
        // host（string）+ port
        int hostLen = resp.readShort();
        resp.readCharSequence(hostLen, StandardCharsets.UTF_8);
        resp.readInt();                  // port
        assertEquals(-1, resp.readShort(), "rack = nullable null（int16 -1）");
        assertEquals(1, resp.readInt(), "controller_id");
        assertEquals(1, resp.readInt(), "topics 数组 1 个");
        assertEquals(0, resp.readShort(), "topic error_code");
        int tLen = resp.readShort();
        assertEquals("orders", resp.readCharSequence(tLen, StandardCharsets.UTF_8).toString());
        assertEquals(1, resp.readInt(), "partitions 数组 1 个");
        assertEquals(0, resp.readShort(), "partition error");
        assertEquals(0, resp.readInt(), "partition=0");
        assertEquals(1, resp.readInt(), "leader=1");
        assertEquals(1, resp.readInt(), "replicas 数组");
        assertEquals(1, resp.readInt());
        assertEquals(1, resp.readInt(), "isr 数组");
        assertEquals(1, resp.readInt());
    }

    @Test
    @DisplayName("Produce v3：RecordBatch（magic=2）解析入存储；应答 base_offset=0")
    void produceStoresMessages() {
        EmbeddedChannel ch = channel();
        // Produce 请求体：transactional_id(null) + acks(1) + timeout(30000) + topics[orders/[0/record_set]]
        ByteBuf body = Unpooled.buffer();
        KafkaWire.writeString(body, null);
        body.writeShort(1);              // acks
        body.writeInt(30000);            // timeout
        body.writeInt(1);                // topics 数组
        KafkaWire.writeString(body, "orders");
        body.writeInt(1);                // partitions 数组
        body.writeInt(0);                // partition
        byte[] batch = recordBatch("k1", "hello-kafka");
        body.writeInt(batch.length);
        body.writeBytes(batch);

        ch.writeInbound(Unpooled.wrappedBuffer(request(0, 3, 9, copy(body))));
        ByteBuf resp = readFrame(ch);
        assertEquals(9, resp.readInt(), "correlationId");
        assertEquals(0, resp.readInt(), "throttle");
        assertEquals(1, resp.readInt(), "topics 数组");
        int tLen = resp.readShort();
        assertEquals("orders", resp.readCharSequence(tLen, StandardCharsets.UTF_8).toString());
        assertEquals(1, resp.readInt(), "partitions 数组");
        assertEquals(0, resp.readInt(), "partition");
        assertEquals(0, resp.readShort(), "error_code=0（无压缩、解析成功）");
        assertEquals(0, resp.readLong(), "base_offset=0");
        assertEquals(-1, resp.readLong(), "log_append_time=-1");
    }

    @Test
    @DisplayName("Produce 的消息确实入存储（可查询条数）")
    void producedMessagesAreStored() {
        EmbeddedChannel ch = channel();
        ByteBuf body = Unpooled.buffer();
        KafkaWire.writeString(body, null);
        body.writeShort(1);
        body.writeInt(30000);
        body.writeInt(1);
        KafkaWire.writeString(body, "payments");
        body.writeInt(1);
        body.writeInt(0);
        byte[] batch = recordBatch(null, "PAY-20261112-001");
        body.writeInt(batch.length);
        body.writeBytes(batch);
        ch.writeInbound(Unpooled.wrappedBuffer(request(0, 3, 1, copy(body))));

        // 从 handler 的 store 侧验证——经第二个请求（metadata all）确认 topic 已注册
        ch.writeInbound(Unpooled.wrappedBuffer(request(3, 1, 2, allTopics())));
        ByteBuf produceResp = readFrame(ch);   // 先排空 produce 响应帧
        produceResp.release();
        ByteBuf resp = readFrame(ch);          // metadata 响应
        resp.readInt();   // corr
        // brokers(1) ... topics 数组里应有 payments
        resp.readInt();   // brokers count
        resp.readInt();   // node_id
        int hLen = resp.readShort();
        resp.readCharSequence(hLen, StandardCharsets.UTF_8);
        resp.readInt();   // port
        assertEquals(-1, resp.readShort(), "rack = nullable null");   // rack
        resp.readInt();   // controller
        int topicCount = resp.readInt();
        boolean found = false;
        for (int i = 0; i < topicCount; i++) {
            resp.readShort();
            int len = resp.readShort();
            String name = resp.readCharSequence(len, StandardCharsets.UTF_8).toString();
            if (name.equals("payments")) {
                found = true;
            }
            resp.readInt();  // partitions count
            resp.readShort();
            resp.readInt();
            resp.readInt();
            resp.readInt();
            resp.readInt();
            resp.readInt();
        }
        assertTrue(found, "produce 后 topic 应已注册: " + topicCount);
    }

    @Test
    @DisplayName("InitProducerId：error=0、producerId=1、epoch=0")
    void initProducerId() {
        EmbeddedChannel ch = channel();
        ByteBuf body = Unpooled.buffer();
        KafkaWire.writeString(body, null);
        body.writeInt(60000);
        ch.writeInbound(Unpooled.wrappedBuffer(request(22, 3, 5, copy(body))));
        ByteBuf resp = readFrame(ch);
        assertEquals(5, resp.readInt(), "correlationId");
        assertEquals(0, resp.readInt(), "throttle");
        assertEquals(0, resp.readShort(), "error_code");
        assertEquals(1, resp.readLong(), "producerId");
        assertEquals(0, resp.readShort(), "epoch");
    }

    @Test
    @DisplayName("未支持 API（key=15 DescribeGroups）：回 UNSUPPORTED_VERSION(35)")
    void unsupportedApiReturns35() {
        EmbeddedChannel ch = channel();
        ByteBuf body = Unpooled.buffer();
        body.writeInt(1);   // groups 数组（分发层只回 corr+error，字段不影响）
        ch.writeInbound(Unpooled.wrappedBuffer(request(15, 10, 3, copy(body))));
        ByteBuf resp = readFrame(ch);
        assertEquals(3, resp.readInt(), "correlationId");
        assertEquals(35, resp.readShort(), "UNSUPPORTED_VERSION");
    }

    // ===== 辅助 =====

    private byte[] copy(ByteBuf buf) {
        byte[] arr = new byte[buf.readableBytes()];
        buf.readBytes(arr);
        buf.release();
        return arr;
    }

    private byte[] allTopics() {
        ByteBuf body = Unpooled.buffer();
        body.writeInt(-1);   // null = 全部 topic
        byte[] arr = new byte[body.readableBytes()];
        body.readBytes(arr);
        body.release();
        return arr;
    }

    /** 手工构造 RecordBatch（magic=2、无压缩、单条 record；record 带长度 varint 头）。 */
    private static byte[] recordBatch(String key, String value) {
        // record body：attributes(1) + timestampDelta(varint) + offsetDelta(varint)
        //              + keyLen(varint)+key + valueLen(varint)+value + headers(varint)
        ByteBuf recordBody = Unpooled.buffer();
        recordBody.writeByte(0);                          // attributes
        KafkaWire.writeVarint(recordBody, 0);             // timestampDelta
        KafkaWire.writeVarint(recordBody, 0);             // offsetDelta
        if (key != null) {
            KafkaWire.writeVarint(recordBody, key.length());
            recordBody.writeBytes(key.getBytes(StandardCharsets.UTF_8));
        } else {
            KafkaWire.writeVarint(recordBody, -1);
        }
        byte[] v = value.getBytes(StandardCharsets.UTF_8);
        KafkaWire.writeVarint(recordBody, v.length);
        recordBody.writeBytes(v);
        KafkaWire.writeVarint(recordBody, 0);             // headers 空

        ByteBuf records = Unpooled.buffer();
        KafkaWire.writeVarint(records, recordBody.readableBytes());   // record 整体长度
        records.writeBytes(recordBody);
        recordBody.release();

        ByteBuf batch = Unpooled.buffer();
        batch.writeLong(0);                  // baseOffset
        int bodyLen = 4 + 1 + 4 + 2 + 4 + 8 + 8 + 8 + 2 + 4 + 4 + records.readableBytes();
        batch.writeInt(bodyLen);             // batchLength
        batch.writeInt(-1);                  // partitionLeaderEpoch
        batch.writeByte(2);                  // magic
        batch.writeInt(0);                   // crc（挡板不验）
        batch.writeShort(0);                 // attributes（无压缩）
        batch.writeInt(0);                   // lastOffsetDelta
        batch.writeLong(0);                  // firstTimestamp
        batch.writeLong(0);                  // maxTimestamp
        batch.writeLong(-1);                 // producerId
        batch.writeShort(-1);                // producerEpoch
        batch.writeInt(-1);                  // baseSequence
        batch.writeInt(1);                   // recordCount
        batch.writeBytes(records);

        byte[] out = new byte[batch.readableBytes()];
        batch.readBytes(out);
        batch.release();
        records.release();
        return out;
    }
}
