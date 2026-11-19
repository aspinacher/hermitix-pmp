package com.bb_docs.hermitix.mock.server.tcp.codec;

import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import com.bb_docs.hermitix.mock.server.tcp.TcpProtocolDecoderAdapter;
import com.bb_docs.hermitix.mock.server.tcp.TcpProtocolEncoderAdapter;
import com.bb_docs.hermitix.mock.server.tcp.context.TcpRequestContext;
import com.bb_docs.hermitix.mock.server.tcp.context.TcpResponseContext;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.TcpCodecFixtures;

/**
 * TCP 编解码器单元测试：通过 Netty EmbeddedChannel 验证各协议编解码器的
 * decode（字节流 → TcpRequestContext）与 encode（ResponseContext → 字节流）完整链路。
 *
 * <p>覆盖：
 * <ul>
 *   <li>FixedHeaderCodec：固定头部（Magic/Version/MsgType/Length）+ Body</li>
 *   <li>LengthPrefixedCodec：长度前缀（默认 4 字节，不含头部）</li>
 *   <li>DelimiterCodec：分隔符文本协议</li>
 * </ul>
 */
class TcpCodecTest {

    // ===== FixedHeaderCodec =====

    @Test
    @DisplayName("fixed-header：响应头 msgType 写进应答头（T-3，此前恒 0）；未给则 0")
    void fixedHeader_responseMsgTypeFromHeader() {
        FixedHeaderCodec codec = new FixedHeaderCodec();

        TcpResponseContext withType = new TcpResponseContext();
        withType.setPayloadText("pong");
        withType.setHeader("msgType", "100");
        ByteBuf a = Unpooled.wrappedBuffer(TcpCodecFixtures.encodeOne(codec, withType));
        try {
            assertEquals(FixedHeaderCodec.MAGIC, a.readShort(), "Magic");
            assertEquals(FixedHeaderCodec.VERSION, a.readByte(), "Version");
            assertEquals(100, a.readByte() & 0xFF, "应答 MsgType 应取自响应头");
        } finally {
            a.release();
        }

        ByteBuf b = Unpooled.wrappedBuffer(TcpCodecFixtures.encodeOne(codec, "pong"));   // 未设 msgType
        try {
            b.readShort();
            b.readByte();
            assertEquals(0, b.readByte() & 0xFF, "未给 msgType 时保持 0（向后兼容）");
        } finally {
            b.release();
        }
    }

    @Test
    @DisplayName("fixed-header：响应头只给 cmdId 时，应答 MsgType 取 cmdId（T-3 别名回退）")
    void fixedHeader_responseMsgTypeFromCmdId() {
        FixedHeaderCodec codec = new FixedHeaderCodec();
        TcpResponseContext resp = new TcpResponseContext();
        resp.setPayloadText("p");
        resp.setHeader("cmdId", "50");
        ByteBuf b = Unpooled.wrappedBuffer(TcpCodecFixtures.encodeOne(codec, resp));
        try {
            b.readShort();
            b.readByte();
            assertEquals(50, b.readByte() & 0xFF, "无 msgType 时应回退 cmdId");
        } finally {
            b.release();
        }
    }

    @Test
    void fixedHeader_roundTrip() {
        FixedHeaderCodec codec = new FixedHeaderCodec();

        // 构造请求：Magic + Version(1) + MsgType(100) + Length(4) + "ping"
        byte[] body = "ping".getBytes(StandardCharsets.UTF_8);
        ByteBuf buf = Unpooled.buffer();
        buf.writeShort(FixedHeaderCodec.MAGIC);
        buf.writeByte(FixedHeaderCodec.VERSION);
        buf.writeByte(100);
        buf.writeInt(body.length);
        buf.writeBytes(body);
        byte[] request = new byte[buf.readableBytes()];
        buf.readBytes(request);
        buf.release();

        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, request);
        assertNotNull(ctx, "应成功解码固定头部请求");
        assertEquals("ping", ctx.getPayloadText());
        assertEquals("100", ctx.getHeader("cmdId"), "cmdId 头部应从 MsgType 提取");
        assertEquals("0xAA55", ctx.getHeader("magic"));

        // encode 回显
        byte[] out = TcpCodecFixtures.encodeOne(codec, "pong");
        assertTrue(out.length >= FixedHeaderCodec.HEADER_SIZE, "输出应含固定头部");
        short magic = (short) ((out[0] & 0xFF) << 8 | (out[1] & 0xFF));
        assertEquals(FixedHeaderCodec.MAGIC, magic, "输出 Magic 应一致");
        assertEquals("pong", new String(out, FixedHeaderCodec.HEADER_SIZE, out.length - FixedHeaderCodec.HEADER_SIZE,
            StandardCharsets.UTF_8));
    }

    @Test
    void fixedHeader_needMoreData_and_error() {
        FixedHeaderCodec codec = new FixedHeaderCodec(64);

        // 不足头部：应返回 needMoreData，不产生请求
        assertNull(TcpCodecFixtures.decodeOne(codec, new byte[]{0x00, 0x01, 0x02}), "不完整头部不应解码出请求");

        // 错误 Magic：应返回 error，不产生请求
        byte[] bad = new byte[100];
        for (int i = 0; i < bad.length; i++) bad[i] = (byte) 0xFF;
        assertNull(TcpCodecFixtures.decodeOne(codec, bad), "无效 Magic 不应解码出请求");
    }

    @Test
    @DisplayName("fixed-header：前导垃圾字节 → 重同步到下一个 Magic 后正常解码")
    void fixedHeader_resyncAfterGarbage() {
        FixedHeaderCodec codec = new FixedHeaderCodec(1024 * 1024);
        byte[] body = "ping".getBytes(StandardCharsets.UTF_8);
        ByteBuf buf = Unpooled.buffer();
        buf.writeByte(0x11);   // 前导垃圾
        buf.writeByte(0x22);
        buf.writeShort(FixedHeaderCodec.MAGIC);
        buf.writeByte(FixedHeaderCodec.VERSION);
        buf.writeByte(100);
        buf.writeInt(body.length);
        buf.writeBytes(body);
        byte[] request = new byte[buf.readableBytes()];
        buf.readBytes(request);
        buf.release();

        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, request);
        assertNotNull(ctx, "应重同步到 Magic 并解码");
        assertEquals("ping", ctx.getPayloadText());
    }

    @Test
    @DisplayName("fixed-header：版本不符 / 长度越界 ⇒ 明确报错")
    void fixedHeader_versionAndLengthErrors() throws Exception {
        FixedHeaderCodec codec = new FixedHeaderCodec(16);
        // 版本 = 2（当前 1）
        ByteBuf v = Unpooled.buffer();
        v.writeShort(FixedHeaderCodec.MAGIC);
        v.writeByte(2);
        v.writeByte(9);
        v.writeInt(0);
        var rv = codec.decode(null, v);
        assertFalse(rv.isSuccess());
        assertTrue(rv.getErrorMessage().contains("version"), rv.getErrorMessage());
        v.release();

        // 长度 1000 > maxBodyLength(16)
        ByteBuf l = Unpooled.buffer();
        l.writeShort(FixedHeaderCodec.MAGIC);
        l.writeByte(FixedHeaderCodec.VERSION);
        l.writeByte(9);
        l.writeInt(1000);
        var rl = codec.decode(null, l);
        assertFalse(rl.isSuccess());
        assertTrue(rl.getErrorMessage().contains("length"), rl.getErrorMessage());
        l.release();
    }

    // ===== LengthPrefixedCodec =====

    @Test
    void lengthPrefixed_roundTrip() {
        LengthPrefixedCodec codec = new LengthPrefixedCodec();

        byte[] body = "hello".getBytes(StandardCharsets.UTF_8);
        ByteBuf buf = Unpooled.buffer();
        buf.writeInt(body.length);
        buf.writeBytes(body);
        byte[] request = new byte[buf.readableBytes()];
        buf.readBytes(request);
        buf.release();

        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, request);
        assertNotNull(ctx, "应成功解码长度前缀请求");
        assertEquals("hello", ctx.getPayloadText());

        byte[] out = TcpCodecFixtures.encodeOne(codec, "world");
        int len = (out[0] & 0xFF) << 24 | (out[1] & 0xFF) << 16 | (out[2] & 0xFF) << 8 | (out[3] & 0xFF);
        assertEquals(5, len, "长度前缀应等于 body 长度");
        assertEquals("world", new String(out, 4, out.length - 4, StandardCharsets.UTF_8));
    }

    @Test
    void lengthPrefixed_needMoreData() {
        LengthPrefixedCodec codec = new LengthPrefixedCodec();
        // 只有长度字段（4字节=100）但无 body
        byte[] partial = new byte[]{0, 0, 0, (byte) 100};
        assertNull(TcpCodecFixtures.decodeOne(codec, partial), "缺少 body 不应解码出请求");
    }

    @Test
    @DisplayName("length-prefixed：lengthIncludesHeader=true 往返（长度含头自身）")
    void lengthPrefixed_includeHeader_roundTrip() {
        LengthPrefixedCodec codec = new LengthPrefixedCodec(1024, 4, true);
        byte[] body = "abc".getBytes(StandardCharsets.UTF_8);
        ByteBuf buf = Unpooled.buffer();
        buf.writeInt(4 + body.length);   // 长度含 4 字节头自身
        buf.writeBytes(body);
        byte[] request = new byte[buf.readableBytes()];
        buf.readBytes(request);
        buf.release();

        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, request);
        assertNotNull(ctx, "含头长度应能解码");
        assertEquals("abc", ctx.getPayloadText());
    }

    @Test
    @DisplayName("length-prefixed：lengthIncludesHeader=true 且长度<头长 → 干净报错，不崩溃")
    void lengthPrefixed_includeHeader_tooShortLength_noCrash() {
        LengthPrefixedCodec codec = new LengthPrefixedCodec(1024, 4, true);
        // 声明长度 2，小于 4 字节头自身 —— 非法，应返回 error（不解码、不抛异常）
        byte[] bad = new byte[]{0, 0, 0, 2, 0x01, 0x02};
        assertNull(TcpCodecFixtures.decodeOne(codec, bad), "长度小于头部自身应报错而非崩溃");
    }

    @Test
    @DisplayName("length-prefixed：2 字节长度域往返")
    void lengthPrefixed_twoByteLengthField() {
        LengthPrefixedCodec codec = new LengthPrefixedCodec(1024, 2, false);
        byte[] body = "hi".getBytes(StandardCharsets.UTF_8);
        ByteBuf buf = Unpooled.buffer();
        buf.writeShort(body.length);
        buf.writeBytes(body);
        byte[] request = new byte[buf.readableBytes()];
        buf.readBytes(request);
        buf.release();

        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, request);
        assertNotNull(ctx, "2 字节长度域应可解码");
        assertEquals("hi", ctx.getPayloadText());
    }

    @Test
    @DisplayName("length-prefixed：长度超上限 ⇒ 报错，不崩溃/不误读")
    void lengthPrefixed_lengthTooLarge() throws Exception {
        LengthPrefixedCodec codec = new LengthPrefixedCodec(10, 4, false);
        ByteBuf buf = Unpooled.buffer();
        buf.writeInt(9999);   // > maxBodyLength=10
        var r = codec.decode(null, buf);
        assertFalse(r.isSuccess());
        assertTrue(r.getErrorMessage().contains("length"), r.getErrorMessage());
        buf.release();
    }

    @Test
    @DisplayName("length-prefixed：含头时按 body 长度判上限（贴边 body 可解码）")
    void lengthPrefixed_includeHeader_boundByBody() {
        LengthPrefixedCodec codec = new LengthPrefixedCodec(10, 4, true);
        ByteBuf buf = Unpooled.buffer();
        buf.writeInt(4 + 10);   // 含头长度 14；body 10 == 上限
        buf.writeBytes(new byte[10]);
        byte[] request = new byte[buf.readableBytes()];
        buf.readBytes(request);
        buf.release();
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, request);
        assertNotNull(ctx, "body 恰等于上限应可解码（上限按 body 判，与 encode 一致）");
    }

    @Test
    @DisplayName("length-prefixed：负长度 ⇒ 报错")
    void lengthPrefixed_negativeLength() throws Exception {
        LengthPrefixedCodec codec = new LengthPrefixedCodec(1024, 4, false);
        ByteBuf buf = Unpooled.buffer();
        buf.writeInt(-1);
        var r = codec.decode(null, buf);
        assertFalse(r.isSuccess());
        buf.release();
    }

    @Test
    @DisplayName("length-prefixed：1 字节长度域往返；编码超出 1 字节范围 ⇒ 报错")
    void lengthPrefixed_oneByteFieldAndEncodeGuard() throws Exception {
        LengthPrefixedCodec codec = new LengthPrefixedCodec(1024, 1, false);
        byte[] body = "abc".getBytes(StandardCharsets.UTF_8);
        ByteBuf buf = Unpooled.buffer();
        buf.writeByte(body.length);
        buf.writeBytes(body);
        byte[] request = new byte[buf.readableBytes()];
        buf.readBytes(request);
        buf.release();
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, request);
        assertNotNull(ctx);
        assertEquals("abc", ctx.getPayloadText());

        // 编码 300 字节 > 255 ⇒ 明确报错，不静默截断
        ByteBuf out = Unpooled.buffer();
        try {
            assertThrows(IllegalArgumentException.class,
                () -> codec.encode(null, new TcpResponseContext().setPayloadText("x".repeat(300)), out));
        } finally {
            out.release();
        }
    }

    @Test
    @DisplayName("length-prefixed：2 字节长度域编码超 65535 ⇒ 报错")
    void lengthPrefixed_twoByteEncodeOverflow() {
        LengthPrefixedCodec codec = new LengthPrefixedCodec(1 << 20, 2, false);
        ByteBuf out = Unpooled.buffer();
        try {
            assertThrows(IllegalArgumentException.class,
                () -> codec.encode(null, new TcpResponseContext().setPayload(new byte[70000]), out));
        } finally {
            out.release();
        }
    }

    @Test
    @DisplayName("length-prefixed：长度 0（空体）往返")
    void lengthPrefixed_zeroLength() {
        LengthPrefixedCodec codec = new LengthPrefixedCodec();
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, new byte[]{0, 0, 0, 0});
        assertNotNull(ctx, "长度 0 应解出空体请求");
        assertEquals("", ctx.getPayloadText());
        assertEquals(4, TcpCodecFixtures.encodeOne(codec, new TcpResponseContext().setPayloadText("")).length,
            "空体编码只写 4 字节长度域");
    }

    @Test
    @DisplayName("各编解码器名与默认构造")
    void codecNamesAndConstructors() {
        assertEquals("length-prefixed", new LengthPrefixedCodec().getName());
        assertEquals("length-prefixed", new LengthPrefixedCodec(100).getName());
        assertEquals("delimiter", new DelimiterCodec().getName());
        assertEquals("delimiter", new DelimiterCodec("|").getName());
        assertEquals("fixed-header", new FixedHeaderCodec().getName());
    }

    // ===== DelimiterCodec =====

    @Test
    void delimiter_roundTrip() {
        DelimiterCodec codec = new DelimiterCodec("\n", 1024, true);

        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, "line1\n".getBytes(StandardCharsets.UTF_8));
        assertNotNull(ctx, "应成功解码分隔符请求");
        assertEquals("line1", ctx.getPayloadText(), "stripDelimiter=true 应剥离分隔符");

        byte[] out = TcpCodecFixtures.encodeOne(codec, "pong");
        String text = new String(out, StandardCharsets.UTF_8);
        assertEquals("pong\n", text, "编码应追加分隔符");
    }

    @Test
    void delimiter_noStrip() {
        DelimiterCodec codec = new DelimiterCodec("\n", 1024, false);
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, "k=v\n".getBytes(StandardCharsets.UTF_8));
        assertNotNull(ctx);
        assertEquals("k=v\n", ctx.getPayloadText(), "stripDelimiter=false 应保留分隔符");
    }

    @Test
    void delimiter_needMoreData() {
        DelimiterCodec codec = new DelimiterCodec("\n", 1024, true);
        assertNull(TcpCodecFixtures.decodeOne(codec, "no-delimiter-yet".getBytes(StandardCharsets.UTF_8)),
            "无分隔符应视为不完整");
    }

    @Test
    @DisplayName("delimiter：多字符分隔符往返；无分隔符且超 maxBodyLength ⇒ 报错")
    void delimiter_multiCharAndLineTooLong() {
        DelimiterCodec multi = new DelimiterCodec("||", 1024, true);
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(multi, "a||".getBytes(StandardCharsets.UTF_8));
        assertNotNull(ctx, "多字符分隔符应可解码");
        assertEquals("a", ctx.getPayloadText());

        DelimiterCodec small = new DelimiterCodec("\n", 4, true);
        assertNull(TcpCodecFixtures.decodeOne(small, "toolongline-no-newline".getBytes(StandardCharsets.UTF_8)),
            "超过 maxBodyLength 且无分隔符应报错（不解码）");
    }

    @Test
    @DisplayName("delimiter：null/空分隔符 ⇒ 构造即拒绝")
    void delimiterEmptyRejected() {
        assertThrows(IllegalArgumentException.class, () -> new DelimiterCodec((String) null), "null 分隔符应拒绝");
        assertThrows(IllegalArgumentException.class, () -> new DelimiterCodec(""), "空分隔符应拒绝");
    }

    @Test
    @DisplayName("length-prefixed：非法 lengthFieldLength（3）回落 4 字节，往返自洽")
    void lengthPrefixed_invalidLengthFieldFallsBackTo4() {
        LengthPrefixedCodec codec = new LengthPrefixedCodec(1024, 3, false);   // 3 非法 ⇒ 回落 4
        byte[] out = TcpCodecFixtures.encodeOne(codec, new TcpResponseContext().setPayloadText("hi"));
        assertEquals(4 + 2, out.length, "应写成 4 字节长度域 + 体");
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, out);
        assertNotNull(ctx);
        assertEquals("hi", ctx.getPayloadText(), "回落 4 字节后可自洽往返");
    }

    @Test
    @DisplayName("length-prefixed：编码体超上限 ⇒ 报错")
    void lengthPrefixed_bodyTooLarge() {
        LengthPrefixedCodec codec = new LengthPrefixedCodec(4, 4, false);   // 体上限 4
        ByteBuf out = Unpooled.buffer();
        try {
            assertThrows(IllegalArgumentException.class,
                () -> codec.encode(null, new TcpResponseContext().setPayloadText("12345"), out));
        } finally {
            out.release();
        }
    }

    @Test
    @DisplayName("fixed-header：体未齐（声明长度 > 实给）⇒ needMoreData")
    void fixedHeader_bodyIncomplete() {
        // Magic(2)+Ver(1)+MsgType(1)+Length(4 BE)=10，但只给 3 字节体
        byte[] frame = {(byte) 0xAA, 0x55, 1, 100, 0, 0, 0, 10, 'a', 'b', 'c'};
        assertNull(TcpCodecFixtures.decodeOne(new FixedHeaderCodec(1024 * 1024), frame), "体未齐应 needMoreData");
    }

    @Test
    @DisplayName("fixed-header：响应头 msgType 非法 ⇒ 应答 MsgType 写 0")
    void fixedHeader_invalidMsgType() {
        FixedHeaderCodec codec = new FixedHeaderCodec(1024 * 1024);
        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("msgType", "zz");   // 既非十进制亦非 HEX
        resp.setPayloadText("x");

        byte[] out = TcpCodecFixtures.encodeOne(codec, resp);
        assertEquals(0, out[3], "非法 msgType 应回落 0（magic[2]+ver[1]+msgType[1] 中的第 4 字节）");
    }

    @Test
    @DisplayName("delimiter：找到分隔符但行超长 ⇒ 报错")
    void delimiterLineTooLong() {
        DelimiterCodec codec = new DelimiterCodec("\n", 2, true);   // 上限 2
        assertNull(TcpCodecFixtures.decodeOne(codec, "aaaa\n".getBytes(StandardCharsets.UTF_8)), "超长行应判失败（不解码）");
    }
}