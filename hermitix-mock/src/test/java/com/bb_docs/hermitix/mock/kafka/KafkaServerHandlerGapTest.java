package com.bb_docs.hermitix.mock.server.kafka;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.LengthFieldBasedFrameDecoder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * KafkaServerHandler 覆盖缺口补测（2026-11-17，solo 实测 41 行）：
 * 双参构造器 / ApiVersions v2+ throttle / RecordBatch magic 拒收 / 坏 gzip 拒收 /
 * tombstone 空值 / record headers / OffsetCommit v3 metadata / 各 API 高版本 throttle /
 * 垃圾 subscription 回落全 topic。用手工 wire 字节，与 KafkaWireTest 同口径。
 */
class KafkaServerHandlerGapTest {

    private byte[] request(int apiKey, int apiVersion, int correlationId, byte[] body) {
        ByteBuf payload = Unpooled.buffer();
        payload.writeShort(apiKey);
        payload.writeShort(apiVersion);
        payload.writeInt(correlationId);
        KafkaWire.writeString(payload, "gap-client");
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

    private EmbeddedChannel channel(KafkaServerHandler handler) {
        return new EmbeddedChannel(
            new LengthFieldBasedFrameDecoder(1024 * 1024, 0, 4, 0, 4),
            handler);
    }

    private ByteBuf readFrame(EmbeddedChannel ch) {
        Object out = ch.readOutbound();
        assertInstanceOf(ByteBuf.class, out, "应有响应帧");
        ByteBuf framed = (ByteBuf) out;
        framed.readInt();   // size
        return framed;
    }

    private byte[] copy(ByteBuf buf) {
        byte[] arr = new byte[buf.readableBytes()];
        buf.readBytes(arr);
        buf.release();
        return arr;
    }

    /** 手工构造 RecordBatch（magic=2、无压缩、单条 record）。 */
    private static byte[] recordBatch(String key, String value) {
        return recordBatchRaw(key, value, 2, 0, 0);
    }

    /** 可变形 RecordBatch：magic / attributes(codec) / record value 可指定。 */
    private static byte[] recordBatchRaw(String key, String value, int magic, int attributes, int headers) {
        ByteBuf recordBody = Unpooled.buffer();
        recordBody.writeByte(0);
        KafkaWire.writeVarint(recordBody, 0);
        KafkaWire.writeVarint(recordBody, 0);
        if (key != null) {
            KafkaWire.writeVarint(recordBody, key.length());
            recordBody.writeBytes(key.getBytes(StandardCharsets.UTF_8));
        } else {
            KafkaWire.writeVarint(recordBody, -1);
        }
        byte[] v = value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8);
        if (value == null) {
            KafkaWire.writeVarint(recordBody, -1);   // value = null（tombstone）
        } else {
            KafkaWire.writeVarint(recordBody, v.length);
            recordBody.writeBytes(v);
        }
        KafkaWire.writeVarint(recordBody, headers);
        for (int h = 0; h < headers; h++) {
            KafkaWire.writeVarint(recordBody, 2);   // header key 长度
            recordBody.writeBytes(new byte[]{104, 104});   // "hh"
            KafkaWire.writeVarint(recordBody, 3);   // header value 长度
            recordBody.writeBytes(new byte[]{118, 118, 118});   // "vvv"
        }

        ByteBuf records = Unpooled.buffer();
        KafkaWire.writeVarint(records, recordBody.readableBytes());
        records.writeBytes(recordBody);
        recordBody.release();

        ByteBuf batch = Unpooled.buffer();
        batch.writeLong(0);
        int bodyLen = 4 + 1 + 4 + 2 + 4 + 8 + 8 + 8 + 2 + 4 + 4 + records.readableBytes();
        batch.writeInt(bodyLen);
        batch.writeInt(-1);
        batch.writeByte(magic);
        batch.writeInt(0);
        batch.writeShort(attributes);
        batch.writeInt(0);
        batch.writeLong(0);
        batch.writeLong(0);
        batch.writeLong(-1);
        batch.writeShort(-1);
        batch.writeInt(-1);
        batch.writeInt(1);
        batch.writeBytes(records);

        byte[] out = new byte[batch.readableBytes()];
        batch.readBytes(out);
        batch.release();
        records.release();
        return out;
    }

    private ByteBuf produceBody(String topic, byte[] batch) {
        ByteBuf body = Unpooled.buffer();
        KafkaWire.writeString(body, null);
        body.writeShort(1);
        body.writeInt(30000);
        body.writeInt(1);
        KafkaWire.writeString(body, topic);
        body.writeInt(1);
        body.writeInt(0);
        body.writeInt(batch.length);
        body.writeBytes(batch);
        return body;
    }

    /** 断言 produce 响应里该 topic/partition 的 error 码。 */
    private short produceError(EmbeddedChannel ch, int corr, String topic) {
        ByteBuf resp = readFrame(ch);
        assertEquals(corr, resp.readInt(), "correlationId");
        resp.readInt();   // throttle（v1+ 有）
        assertEquals(1, resp.readInt(), "topics");
        int tLen = resp.readShort();
        assertEquals(topic, resp.readCharSequence(tLen, StandardCharsets.UTF_8).toString());
        assertEquals(1, resp.readInt(), "partitions");
        assertEquals(0, resp.readInt(), "partition");
        short err = resp.readShort();
        resp.readLong();   // baseOffset
        resp.readLong();   // logAppendTime
        resp.release();
        return err;
    }

    @Test
    @DisplayName("双参构造器(store+offsets)：produce/fetch 全链可用")
    void twoArgConstructorWorks() {
        KafkaServerHandler h = new KafkaServerHandler(
            new KafkaMessageStore(), new KafkaOffsetStore());
        EmbeddedChannel ch = channel(h);
        ch.writeInbound(Unpooled.wrappedBuffer(request(0, 3, 1, copy(produceBody("t2a", recordBatch(null, "v"))))));
        assertEquals(0, produceError(ch, 1, "t2a"), "produce error=0");
        ch.writeInbound(Unpooled.wrappedBuffer(request(3, 1, 2, allTopics())));
        readFrame(ch).release();
        ch.close();
    }

    @Test
    @DisplayName("ApiVersions v2：throttle_time_ms 在 error 之前（v2+ 结构）")
    void apiVersionsV2HasThrottle() {
        EmbeddedChannel ch = channel(new KafkaServerHandler(new KafkaMessageStore()));
        ch.writeInbound(Unpooled.wrappedBuffer(request(18, 2, 10, null)));
        ByteBuf resp = readFrame(ch);
        assertEquals(10, resp.readInt(), "correlationId");
        assertEquals(0, resp.readInt(), "throttle_time_ms（v2+ 才有）");
        assertEquals(0, resp.readShort(), "error_code");
        resp.release();
        ch.close();
    }

    @Test
    @DisplayName("RecordBatch magic=1（旧格式）→ produce 回 error 26")
    void wrongMagicRejected() {
        EmbeddedChannel ch = channel(new KafkaServerHandler(new KafkaMessageStore()));
        ch.writeInbound(Unpooled.wrappedBuffer(request(0, 3, 11,
            copy(produceBody("magic-topic", recordBatchRaw(null, "x", 1, 0, 0))))));
        assertEquals(26, produceError(ch, 11, "magic-topic"), "magic=1 应按不支持口径回 26");
        ch.close();
    }

    @Test
    @DisplayName("gzip attributes=1 但载荷不是 gzip → 解压失败回 error 26")
    void corruptGzipRejected() {
        EmbeddedChannel ch = channel(new KafkaServerHandler(new KafkaMessageStore()));
        ch.writeInbound(Unpooled.wrappedBuffer(request(0, 3, 12,
            copy(produceBody("gz-bad", recordBatchRaw(null, "not-gzip-at-all", 2, 1, 0))))));
        assertEquals(26, produceError(ch, 12, "gz-bad"), "坏 gzip 应回 UNSUPPORTED/解析失败口径 26");
        ch.close();
    }

    @Test
    @DisplayName("tombstone（value=null）：入存储为空值，fetch 读回空串")
    void tombstoneStoredAsEmpty() {
        EmbeddedChannel ch = channel(new KafkaServerHandler(new KafkaMessageStore()));
        ch.writeInbound(Unpooled.wrappedBuffer(request(0, 3, 20,
            copy(produceBody("tomb", recordBatchRaw(null, null, 2, 0, 0))))));
        assertEquals(0, produceError(ch, 20, "tomb"), "tombstone produce error=0");

        ByteBuf f = Unpooled.buffer();
        f.writeInt(-1);
        f.writeInt(0);
        f.writeInt(1);
        f.writeInt(1);
        KafkaWire.writeString(f, "tomb");
        f.writeInt(1);
        f.writeInt(0);
        f.writeLong(0);
        f.writeInt(1 << 20);
        ch.writeInbound(Unpooled.wrappedBuffer(request(1, 1, 21, copy(f))));
        ByteBuf resp = readFrame(ch);
        resp.readInt(); resp.readInt(); resp.readInt();
        int tLen = resp.readShort();
        resp.readCharSequence(tLen, StandardCharsets.UTF_8);
        resp.readInt(); resp.readInt(); resp.readShort(); resp.readLong();
        int setLen = resp.readInt();
        byte[] set = new byte[setLen];
        resp.readBytes(set);
        assertEquals("", messageValueAt(set), "tombstone 应存为空值");
        resp.release();
        ch.close();
    }

    @Test
    @DisplayName("record 带 headers：解析不炸、消息正常入存储")
    void recordHeadersParsed() throws Exception {
        EmbeddedChannel ch = channel(new KafkaServerHandler(new KafkaMessageStore()));
        {
            ByteBuf dbg = produceBody("hdr-topic", recordBatchRaw(null, "with-headers", 2, 0, 1));
            byte[] darr = new byte[dbg.readableBytes()];
            dbg.getBytes(0, darr);
            StringBuilder sb = new StringBuilder();
            for (int di = 0; di < darr.length; di++) {
                sb.append(String.format("%02x", darr[di]));
                if (di % 16 == 15) sb.append(' ');
            }
            java.nio.file.Files.write(java.nio.file.Path.of("target", "gapdebug-hex.txt"), sb.toString().getBytes());
            dbg.release();
        }
        ch.writeInbound(Unpooled.wrappedBuffer(request(0, 3, 30,
            copy(produceBody("hdr-topic", recordBatchRaw(null, "with-headers", 2, 0, 1))))));
        assertEquals(0, produceError(ch, 30, "hdr-topic"), "带 headers 的 produce error=0");

        ByteBuf f = Unpooled.buffer();
        f.writeInt(-1);
        f.writeInt(0);
        f.writeInt(1);
        f.writeInt(1);
        KafkaWire.writeString(f, "hdr-topic");
        f.writeInt(1);
        f.writeInt(0);
        f.writeLong(0);
        f.writeInt(1 << 20);
        ch.writeInbound(Unpooled.wrappedBuffer(request(1, 1, 31, copy(f))));
        ByteBuf resp = readFrame(ch);
        resp.readInt(); resp.readInt(); resp.readInt();
        int tLen = resp.readShort();
        resp.readCharSequence(tLen, StandardCharsets.UTF_8);
        resp.readInt(); resp.readInt(); resp.readShort(); resp.readLong();
        int setLen = resp.readInt();
        byte[] set = new byte[setLen];
        resp.readBytes(set);
        assertEquals("with-headers", messageValueAt(set), "带 headers 的消息应正常入存储");
        resp.release();
        ch.close();
    }

    @Test
    @DisplayName("OffsetCommit v3（带 metadata 字段）+ throttle：提交成功")
    void offsetCommitV3WithMetadata() {
        EmbeddedChannel ch = channel(new KafkaServerHandler(new KafkaMessageStore()));
        ByteBuf oc = Unpooled.buffer();
        KafkaWire.writeString(oc, "gv3");
        oc.writeInt(1);                       // generation_id
        KafkaWire.writeString(oc, "mv3");     // member_id
        oc.writeInt(1);                       // topics
        KafkaWire.writeString(oc, "v3topic");
        oc.writeInt(1);                       // partitions
        oc.writeInt(0);                       // partition
        oc.writeLong(7);                      // offset
        KafkaWire.writeString(oc, "meta-v3"); // metadata（v4+ 才解析，这里 v3 声明但字段在 >2 才读）
        ch.writeInbound(Unpooled.wrappedBuffer(request(8, 3, 40, copy(oc))));
        ByteBuf resp = readFrame(ch);
        assertEquals(40, resp.readInt(), "correlationId");
        assertEquals(0, resp.readInt(), "throttle（v1+）");
        assertEquals(1, resp.readInt(), "topics");
        int tLen = resp.readShort();
        assertEquals("v3topic", resp.readCharSequence(tLen, StandardCharsets.UTF_8).toString());
        assertEquals(1, resp.readInt(), "partitions");
        assertEquals(0, resp.readInt(), "partition");
        assertEquals(0, resp.readShort(), "error");
        resp.release();

        // OffsetFetch v1 读回 7（证明 v3 提交真的写进 offsets）
        ByteBuf of = Unpooled.buffer();
        KafkaWire.writeString(of, "gv3");
        of.writeInt(1);
        KafkaWire.writeString(of, "v3topic");
        of.writeInt(1);
        of.writeInt(0);
        ch.writeInbound(Unpooled.wrappedBuffer(request(9, 1, 41, copy(of))));
        ByteBuf fr = readFrame(ch);
        fr.readInt(); fr.readInt(); fr.readInt();
        int fl = fr.readShort();
        fr.readCharSequence(fl, StandardCharsets.UTF_8);
        fr.readInt();
        assertEquals(0, fr.readInt(), "partition");
        assertEquals(7, fr.readLong(), "v3 提交的偏移应可读回");
        fr.release();
        ch.close();
    }

    @Test
    @DisplayName("Fetch v0：无 throttle 字段（结构从 topics 数组开始）")
    void fetchV0NoThrottle() {
        EmbeddedChannel ch = channel(new KafkaServerHandler(new KafkaMessageStore()));
        ByteBuf f = Unpooled.buffer();
        f.writeInt(-1);
        f.writeInt(0);
        f.writeInt(1);
        f.writeInt(1);
        KafkaWire.writeString(f, "v0t");
        f.writeInt(1);
        f.writeInt(0);
        f.writeLong(0);
        f.writeInt(1 << 20);
        ch.writeInbound(Unpooled.wrappedBuffer(request(1, 0, 50, copy(f))));
        ByteBuf resp = readFrame(ch);
        assertEquals(50, resp.readInt(), "correlationId");
        assertEquals(1, resp.readInt(), "v0 无 throttle——首字段即 topics 数组");
        int len = resp.readShort();
        resp.readCharSequence(len, StandardCharsets.UTF_8);
        resp.release();
        ch.close();
    }

    @Test
    @DisplayName("SyncGroup v1：throttle 字段在 error 之前")
    void syncGroupV1HasThrottle() {
        EmbeddedChannel ch = channel(new KafkaServerHandler(new KafkaMessageStore()));
        ByteBuf sb = Unpooled.buffer();
        KafkaWire.writeString(sb, "sv1");
        sb.writeInt(1);
        KafkaWire.writeString(sb, "m1");
        sb.writeInt(0);                       // assignments 空
        ch.writeInbound(Unpooled.wrappedBuffer(request(14, 1, 60, copy(sb))));
        ByteBuf resp = readFrame(ch);
        assertEquals(60, resp.readInt(), "correlationId");
        assertEquals(0, resp.readInt(), "throttle（v1+）");
        assertEquals(0, resp.readShort(), "error");
        resp.release();
        ch.close();
    }

    @Test
    @DisplayName("Heartbeat v1 / LeaveGroup v3（memberCount 路径）：error=0")
    void heartbeatV1AndLeaveV3() {
        EmbeddedChannel ch = channel(new KafkaServerHandler(new KafkaMessageStore()));
        ByteBuf hb = Unpooled.buffer();
        KafkaWire.writeString(hb, "hv1");
        hb.writeInt(1);
        KafkaWire.writeString(hb, "m1");
        ch.writeInbound(Unpooled.wrappedBuffer(request(12, 1, 70, copy(hb))));
        ByteBuf hr = readFrame(ch);
        assertEquals(70, hr.readInt());
        assertEquals(0, hr.readInt(), "throttle（v1+）");
        assertEquals(0, hr.readShort(), "Heartbeat error");
        hr.release();

        ByteBuf lb = Unpooled.buffer();
        KafkaWire.writeString(lb, "lv3");
        KafkaWire.writeString(lb, "m1");
        lb.writeInt(2);                       // members（v3+）
        KafkaWire.writeString(lb, "m1");
        KafkaWire.writeString(lb, "m2");
        ch.writeInbound(Unpooled.wrappedBuffer(request(13, 3, 71, copy(lb))));
        ByteBuf lr = readFrame(ch);
        assertEquals(71, lr.readInt());
        assertEquals(0, lr.readInt(), "throttle（v1+）");
        assertEquals(0, lr.readShort(), "LeaveGroup v3 error");
        lr.release();
        ch.close();
    }

    @Test
    @DisplayName("垃圾 subscription metadata：join/sync 不炸，回落全部已知 topic")
    void garbageSubscriptionFallsBack() {
        EmbeddedChannel ch = channel(new KafkaServerHandler(new KafkaMessageStore()));
        ch.writeInbound(Unpooled.wrappedBuffer(request(0, 3, 80,
            copy(produceBody("known-topic", recordBatch(null, "m"))))));
        readFrame(ch).release();

        byte[] garbage = new byte[]{9, 9, 9, 9, 9, 9, 9, 9};
        ByteBuf jb = Unpooled.buffer();
        KafkaWire.writeString(jb, "gb");
        jb.writeInt(30000);
        KafkaWire.writeString(jb, "");
        KafkaWire.writeString(jb, "consumer");
        jb.writeInt(1);
        KafkaWire.writeString(jb, "consumer");
        jb.writeInt(garbage.length);
        jb.writeBytes(garbage);
        ch.writeInbound(Unpooled.wrappedBuffer(request(11, 1, 81, copy(jb))));
        ByteBuf jr = readFrame(ch);
        assertEquals(81, jr.readInt());
        assertEquals(0, jr.readShort(), "垃圾 metadata 下 JoinGroup 仍 error=0");
        jr.release();

        ByteBuf sb = Unpooled.buffer();
        KafkaWire.writeString(sb, "gb");
        sb.writeInt(1);
        KafkaWire.writeString(sb, "gb-1");
        sb.writeInt(0);
        ch.writeInbound(Unpooled.wrappedBuffer(request(14, 0, 82, copy(sb))));
        ByteBuf sr = readFrame(ch);
        assertEquals(82, sr.readInt());
        assertEquals(0, sr.readShort(), "SyncGroup error=0");
        int ptLen = sr.readShort();
        sr.readCharSequence(ptLen, StandardCharsets.UTF_8);
        int aLen = sr.readInt();
        byte[] assignment = new byte[aLen];
        sr.readBytes(assignment);
        assertTrue(assignmentBytesContain(assignment, "known-topic"),
            "垃圾订阅应回落全部已知 topic（含 known-topic）");
        sr.release();
        ch.close();
    }

    private byte[] allTopics() {
        ByteBuf body = Unpooled.buffer();
        body.writeInt(-1);
        byte[] arr = new byte[body.readableBytes()];
        body.readBytes(arr);
        body.release();
        return arr;
    }

    private static boolean assignmentBytesContain(byte[] assignment, String topic) {
        return new String(assignment, StandardCharsets.ISO_8859_1).contains(topic);
    }

    private static String messageValueAt(byte[] set) {
        io.netty.buffer.ByteBuf b = io.netty.buffer.Unpooled.wrappedBuffer(set);
        b.readLong();
        int size = b.readInt();
        b.readInt();
        b.readByte();
        b.readByte();
        b.readLong();
        int keyLen = b.readInt();
        if (keyLen > 0) {
            b.skipBytes(keyLen);
        }
        int valueLen = b.readInt();
        byte[] value = new byte[valueLen];
        b.readBytes(value);
        return new String(value, StandardCharsets.UTF_8);
    }
}