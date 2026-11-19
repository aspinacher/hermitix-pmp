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
 * 银行协议编解码器单元测试：
 * Iso8583RawCodec（4 字节头拆包透传）、Iso8583Codec（位图+域解析）、Iso20022Codec（长度前缀+XML）。
 */
class BankCodecTest {

    /** 直调 decode（不经 EmbeddedChannel），取原始 DecodeResult 以便断言「明确失败」。 */
    private TcpProtocolDecoder.DecodeResult decodeResult(TcpProtocolDecoder codec, byte[] bytes) throws Exception {
        return codec.decode(null, Unpooled.wrappedBuffer(bytes));
    }

    /** 构造 8583 帧字节：Length(2) + TPDU(2) + body。 */
    private byte[] frame(byte[] tpdu, byte[] body) {
        ByteBuf buf = Unpooled.buffer();
        buf.writeShort(2 + body.length);
        buf.writeBytes(tpdu);
        buf.writeBytes(body);
        byte[] out = new byte[buf.readableBytes()];
        buf.readBytes(out);
        buf.release();
        return out;
    }

    @Test
    @DisplayName("iso20022：长度 0（空体）⇒ 空载荷、无 messageType")
    void iso20022_empty() {
        Iso20022Codec codec = new Iso20022Codec(65536, 4);
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, new byte[]{0, 0, 0, 0});
        assertNotNull(ctx);
        assertEquals("", ctx.getPayloadText());
        assertNull(ctx.getHeader("messageType"), "空体无根元素");
    }

    @Test
    @DisplayName("iso20022：length 头为**体长**（与 lengthIncludesHeader 配置无关）")
    void iso20022_lengthHeaderIsBodyLength() {
        Iso20022Codec codec = new Iso20022Codec(65536, 4, true);   // 长度含头
        byte[] xb = "<a/>".getBytes(StandardCharsets.UTF_8);
        ByteBuf buf = Unpooled.buffer();
        buf.writeInt(4 + xb.length);   // 长度域含头自身
        buf.writeBytes(xb);
        byte[] request = new byte[buf.readableBytes()];
        buf.readBytes(request);
        buf.release();

        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, request);
        assertNotNull(ctx);
        assertEquals(String.valueOf(xb.length), ctx.getHeader("length"),
            "length 头应为体长（此前为原始长度域，语义随配置而变）");
    }

    @Test
    @DisplayName("iso8583：某域响应头置 null ⇒ 不进位图（不产生错位报文）")
    void iso8583_nullFieldNotInBitmap() {
        Iso8583Codec codec = new Iso8583Codec(4096, 0);
        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("tpdu", "0001");
        resp.setHeader("msgType", "0110");
        resp.setHeader("field39", "00");
        resp.setHeader("field11", null);   // 键存在、值 null

        byte[] out = TcpCodecFixtures.encodeOne(codec, resp);
        TcpRequestContext d = TcpCodecFixtures.decodeOne(codec, out);
        assertNotNull(d, "不再产生位图/报文错位的坏帧");
        assertEquals("00", d.getHeader("field39"));
        assertNull(d.getHeader("field11"), "null 值域不应进位图/报文");
    }

    @Test
    @DisplayName("iso8583：非法 tpdu / 二进制域非 hex ⇒ 编码报错（不抛 NumberFormatException）")
    void iso8583_encodeBadInputs() {
        Iso8583Codec codec = new Iso8583Codec(4096, 0);

        TcpResponseContext badTpdu = new TcpResponseContext();
        badTpdu.setHeader("msgType", "0110");
        badTpdu.setHeader("tpdu", "ZZZZ");
        ByteBuf o1 = Unpooled.buffer();
        try {
            assertThrows(IllegalArgumentException.class, () -> codec.encode(null, badTpdu, o1));
        } finally {
            o1.release();
        }

        TcpResponseContext badBin = new TcpResponseContext();
        badBin.setHeader("msgType", "0110");
        badBin.setHeader("field52", "GGGGGGGGGGGGGGGG");   // 非 hex
        ByteBuf o2 = Unpooled.buffer();
        try {
            assertThrows(IllegalArgumentException.class, () -> codec.encode(null, badBin, o2));
        } finally {
            o2.release();
        }
    }

    @Test
    @DisplayName("iso8583-raw：编码超最大体长 / 长度域溢出 ⇒ 报错")
    void rawCodec_encodeGuards() {
        Iso8583RawCodec small = new Iso8583RawCodec(10, 0);
        ByteBuf o1 = Unpooled.buffer();
        try {
            assertThrows(IllegalArgumentException.class,
                () -> small.encode(null, new TcpResponseContext().setPayload(new byte[20]), o1));
        } finally {
            o1.release();
        }

        Iso8583RawCodec big = new Iso8583RawCodec(1 << 20, 0);
        ByteBuf o2 = Unpooled.buffer();
        try {
            assertThrows(IllegalArgumentException.class,
                () -> big.encode(null, new TcpResponseContext().setPayload(new byte[70000]), o2),
                "超过 2 字节长度域上限应报错");
        } finally {
            o2.release();
        }
    }

    @Test
    @DisplayName("BankCodecTest：编解码器名与默认构造")
    void bankCodecNames() {
        assertEquals("iso8583", new Iso8583Codec().getName());
        assertEquals("iso8583-raw", new Iso8583RawCodec().getName());
        assertEquals("iso20022", new Iso20022Codec().getName());
    }

    // ===== Iso8583RawCodec（透传） =====

    @Test
    @DisplayName("iso8583-raw：拆包透传 body 并提取 TPDU")
    void rawCodec_roundTrip() {
        Iso8583RawCodec codec = new Iso8583RawCodec(1024, 0);

        byte[] body = "0100raw-body".getBytes(StandardCharsets.US_ASCII);
        byte[] request = frame(new byte[]{0x00, 0x01}, body);

        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, request);
        assertNotNull(ctx, "应成功解码");
        assertEquals(new String(body, StandardCharsets.US_ASCII), ctx.getPayloadText());
        assertEquals("0001", ctx.getHeader("tpdu"), "TPDU 应为 0001");
    }

    @Test
    @DisplayName("iso8583-raw：不完整帧返回 null（needMoreData）")
    void rawCodec_needMoreData() {
        Iso8583RawCodec codec = new Iso8583RawCodec(1024, 0);
        assertNull(TcpCodecFixtures.decodeOne(codec, new byte[]{0x00, 0x30}), "长度字段未齐不应解码");
        assertNull(TcpCodecFixtures.decodeOne(codec, new byte[]{0x00, 0x30, 0x00, 0x01}), "body 未齐不应解码");
    }

    @Test
    @DisplayName("iso8583-raw：lengthBias 修正（银联 +2）")
    void rawCodec_lengthBias() {
        // 银联：Length 含 TPDU 但另需 +2 修正的变体
        Iso8583RawCodec codec = new Iso8583RawCodec(1024, 2);

        byte[] body = "ABCD".getBytes(StandardCharsets.US_ASCII);
        // Length = 2(TPDU) + body + 2(bias)
        ByteBuf buf = Unpooled.buffer();
        buf.writeShort(2 + body.length + 2);
        buf.writeShort(0x0001);
        buf.writeBytes(body);
        byte[] request = new byte[buf.readableBytes()];
        buf.readBytes(request);
        buf.release();

        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, request);
        assertNotNull(ctx);
        assertEquals("ABCD", ctx.getPayloadText());
    }

    @Test
    @DisplayName("iso8583-raw：encode 回写 Length+TPDU+body")
    void rawCodec_encode() {
        Iso8583RawCodec codec = new Iso8583RawCodec(1024, 0);
        ResponseContext resp = new TcpResponseContext().setPayloadText("RESP");
        resp.setHeader("tpdu", "0101");

        byte[] out = TcpCodecFixtures.encodeOne(codec, resp);
        assertEquals(8, out.length, "2(长度)+2(TPDU)+4(body)");
        assertEquals(0x00, out[0]);
        assertEquals(0x06, out[1], "长度=TPDU(2)+body(4)");
        assertEquals(0x01, out[2]);
        assertEquals(0x01, out[3]);
        assertEquals("RESP", new String(out, 4, 4, StandardCharsets.US_ASCII));
    }

    // ===== Iso8583Codec（位图域解析） =====

    /** 拼接 8583 报文体：msgType(ASCII) + 位图(二进制) + 域数据(ASCII)。 */
    private byte[] build8583Body(String msgType, byte[] bitmap, String fieldData) {
        byte[] msgTypeBytes = msgType.getBytes(StandardCharsets.US_ASCII);
        byte[] fieldBytes = fieldData.getBytes(StandardCharsets.US_ASCII);
        byte[] body = new byte[msgTypeBytes.length + bitmap.length + fieldBytes.length];
        System.arraycopy(msgTypeBytes, 0, body, 0, msgTypeBytes.length);
        System.arraycopy(bitmap, 0, body, msgTypeBytes.length, bitmap.length);
        System.arraycopy(fieldBytes, 0, body, msgTypeBytes.length + bitmap.length, fieldBytes.length);
        return body;
    }

    /** 构造 8583 报文：头 + msgType + 位图 + 域2(LLVAR)+域3(定长6)+域4(定长12)。 */
    private byte[] build8583Message() {
        byte[] bitmap = new byte[8];
        Iso8583Codec.setBitmapBit(bitmap, 2);
        Iso8583Codec.setBitmapBit(bitmap, 3);
        Iso8583Codec.setBitmapBit(bitmap, 4);
        String fieldData = "10" + "1234567890"    // 域2：LLVAR(2)+10位账号
            + "000000"                            // 域3：处理码 定长6
            + "000000050000";                     // 域4：金额 定长12
        return frame(new byte[]{0x00, 0x01}, build8583Body("0100", bitmap, fieldData));
    }

    @Test
    @DisplayName("iso8583：位图域解析（msgType/field2/field3/field4）")
    void iso8583_decodeFields() {
        Iso8583Codec codec = new Iso8583Codec(4096, 0);

        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, build8583Message());
        assertNotNull(ctx, "应成功解析 8583 报文");
        assertEquals("0100", ctx.getHeader("msgType"));
        assertEquals("1234567890", ctx.getHeader("field2"), "域2 主账号");
        assertEquals("000000", ctx.getHeader("field3"), "域3 处理码");
        assertEquals("000000050000", ctx.getHeader("field4"), "域4 金额");
        assertEquals("0001", ctx.getHeader("tpdu"));
    }

    @Test
    @DisplayName("iso8583：多域解析（LLVAR 2 + 定长 11 + LLVAR 32）")
    void iso8583_multiFields() {
        byte[] bitmap = new byte[8];
        Iso8583Codec.setBitmapBit(bitmap, 2);
        Iso8583Codec.setBitmapBit(bitmap, 11);
        Iso8583Codec.setBitmapBit(bitmap, 32);
        String fieldData = "10" + "1234567890"      // 域2：LLVAR(2)+10 位
            + "000123"                              // 域11：定长6
            + "07" + "8888888";                     // 域32：LLVAR(2)+7 位
        byte[] msg = frame(new byte[]{0x00, 0x01}, build8583Body("0200", bitmap, fieldData));

        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(new Iso8583Codec(4096, 0), msg);
        assertNotNull(ctx);
        assertEquals("0200", ctx.getHeader("msgType"));
        assertEquals("1234567890", ctx.getHeader("field2"));
        assertEquals("000123", ctx.getHeader("field11"));
        assertEquals("8888888", ctx.getHeader("field32"));
    }

    @Test
    @DisplayName("iso8583：不完整报文返回 null")
    void iso8583_needMoreData() {
        Iso8583Codec codec = new Iso8583Codec(4096, 0);
        assertNull(TcpCodecFixtures.decodeOne(codec, new byte[]{0x00, 0x20}), "头未齐");
        byte[] full = build8583Message();
        assertNull(TcpCodecFixtures.decodeOne(codec, java.util.Arrays.copyOf(full, full.length - 5)), "body 截断");
    }

    @Test
    @DisplayName("iso8583：encode 从响应头重建位图报文")
    void iso8583_encodeRoundTrip() {
        Iso8583Codec codec = new Iso8583Codec(4096, 0);

        // 先解码一条请求
        TcpRequestContext request = TcpCodecFixtures.decodeOne(codec, build8583Message());
        assertNotNull(request);

        // 按响应头重建
        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("tpdu", request.getHeader("tpdu"));
        resp.setHeader("msgType", "0110");
        resp.setHeader("field2", "1234567890");
        resp.setHeader("field39", "00");
        resp.setPayloadText("ignored");

        byte[] out = TcpCodecFixtures.encodeOne(codec, resp);
        // 再解码回来的报文
        TcpRequestContext decoded = TcpCodecFixtures.decodeOne(codec, out);
        assertNotNull(decoded, "重建报文应可再解析");
        assertEquals("0110", decoded.getHeader("msgType"));
        assertEquals("1234567890", decoded.getHeader("field2"));
        assertEquals("00", decoded.getHeader("field39"));
    }

    @Test
    @DisplayName("iso8583：第二位图（域 65+）解析")
    void iso8583_secondaryBitmap() {
        // 手工构造带第二位图的报文：域 70（网络管理）
        byte[] bitmap = new byte[16];
        bitmap[0] = (byte) 0x80; // 指示存在第二位图
        Iso8583Codec.setBitmapBit(bitmap, 70);

        byte[] frameBytes = frame(new byte[]{0x00, 0x01},
            build8583Body("0800", bitmap, "301"));

        Iso8583Codec codec = new Iso8583Codec(4096, 0);
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, frameBytes);
        assertNotNull(ctx);
        assertEquals("0800", ctx.getHeader("msgType"));
        assertEquals("301", ctx.getHeader("field70"), "第二位图域 70 应被解析");
    }

    @Test
    @DisplayName("iso8583：定长域长度不符 / msgType 非 4 字符 ⇒ 编码报错（不产出自相矛盾帧）")
    void iso8583_encodeValidation() {
        Iso8583Codec codec = new Iso8583Codec(4096, 0);

        TcpResponseContext badField = new TcpResponseContext();
        badField.setHeader("tpdu", "0001");
        badField.setHeader("msgType", "0110");
        badField.setHeader("field4", "12345");   // 定长 12，给 5 字节
        ByteBuf out1 = Unpooled.buffer();
        try {
            assertThrows(IllegalArgumentException.class, () -> codec.encode(null, badField, out1),
                "定长域长度不符应报错");
        } finally {
            out1.release();
        }

        TcpResponseContext badMsg = new TcpResponseContext();
        badMsg.setHeader("msgType", "01");        // 非 4 字符
        ByteBuf out2 = Unpooled.buffer();
        try {
            assertThrows(IllegalArgumentException.class, () -> codec.encode(null, badMsg, out2),
                "msgType 非 4 字符应报错");
        } finally {
            out2.release();
        }
    }

    @Test
    @DisplayName("iso8583：LLLVAR 域（48）往返（长度前缀 3 位）")
    void iso8583_lllvarRoundTrip() {
        Iso8583Codec codec = new Iso8583Codec(4096, 0);
        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("tpdu", "0001");
        resp.setHeader("msgType", "0110");
        resp.setHeader("field48", "HELLO");

        byte[] out = TcpCodecFixtures.encodeOne(codec, resp);
        TcpRequestContext decoded = TcpCodecFixtures.decodeOne(codec, out);
        assertNotNull(decoded, "LLLVAR 报文应可再解析");
        assertEquals("HELLO", decoded.getHeader("field48"));
    }

    @Test
    @DisplayName("iso8583：encode 含域 65+ ⇒ 置位域1（次位图指示位），可再解析")
    void iso8583_encodeSecondaryBitmap() {
        Iso8583Codec codec = new Iso8583Codec(4096, 0);

        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("tpdu", "0001");
        resp.setHeader("msgType", "0810");
        resp.setHeader("field70", "301");   // 网络管理，位于第二位图

        byte[] out = TcpCodecFixtures.encodeOne(codec, resp);
        // 编码出的位图首字节最高位应为 1（域1 指示存在次位图）
        byte[] body = java.util.Arrays.copyOfRange(out, 4, out.length);   // 去 4 字节头
        assertEquals("0810", new String(body, 0, 4, StandardCharsets.US_ASCII));
        assertTrue((body[4] & 0x80) != 0, "含域 65+ 时首位图首字节最高位应为 1");

        TcpRequestContext decoded = TcpCodecFixtures.decodeOne(codec, out);
        assertNotNull(decoded, "含次位图的编码报文应可再解析");
        assertEquals("301", decoded.getHeader("field70"));
        assertEquals(32, decoded.getHeader("bitmap").length(), "应为 16 字节位图（32 HEX）");
    }

    @Test
    @DisplayName("iso8583：二进制域（type=1）编解码对称 —— 域52 按字节而非 ASCII 写出")
    void iso8583_encodeBinaryField() {
        Iso8583Codec codec = new Iso8583Codec(4096, 0);

        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("tpdu", "0001");
        resp.setHeader("msgType", "0110");
        resp.setHeader("field52", "1122334455667788");   // PIN：8 字节二进制（HEX）

        byte[] out = TcpCodecFixtures.encodeOne(codec, resp);
        // 域52 为定长 8 二进制 ⇒ 报文里应是 8 个原始字节，而非 16 个 ASCII 字符
        // 报文：length(2)+tpdu(2)+msgType(4)+bitmap(8)+域52(8) = 24
        assertEquals(24, out.length, "域52 应写成 8 个原始字节");

        TcpRequestContext decoded = TcpCodecFixtures.decodeOne(codec, out);
        assertNotNull(decoded);
        assertEquals("1122334455667788", decoded.getHeader("field52"), "二进制域应往返一致");
    }

    @Test
    @DisplayName("iso8583：遇到未定义域 ⇒ 明确失败（不再把剩余字节吞进该域，T-6）")
    void iso8583_undefinedFieldFails() throws Exception {
        byte[] bitmap = new byte[8];
        Iso8583Codec.setBitmapBit(bitmap, 2);
        Iso8583Codec.setBitmapBit(bitmap, 5);   // 域5 未在 FIELDS 规格中定义
        byte[] msg = frame(new byte[]{0x00, 0x01},
            build8583Body("0100", bitmap, "10" + "1234567890" + "abcdef"));

        TcpProtocolDecoder.DecodeResult r = decodeResult(new Iso8583Codec(4096, 0), msg);
        assertFalse(r.isSuccess(), "未定义域应明确失败，而非吞并剩余字节");
        assertTrue(r.getErrorMessage().contains("未定义域"), r.getErrorMessage());
    }

    @Test
    @DisplayName("iso8583：位图未声明的尾部字节 ⇒ 明确失败（不静默吞掉，T-6）")
    void iso8583_trailingBytesFail() throws Exception {
        byte[] bitmap = new byte[8];
        Iso8583Codec.setBitmapBit(bitmap, 3);   // 只声明域3（定长6）
        byte[] msg = frame(new byte[]{0x00, 0x01},
            build8583Body("0100", bitmap, "000000" + "JUNK"));   // 多给 4 字节

        TcpProtocolDecoder.DecodeResult r = decodeResult(new Iso8583Codec(4096, 0), msg);
        assertFalse(r.isSuccess(), "位图与报文不一致应明确失败");
        assertTrue(r.getErrorMessage().contains("未消费") || r.getErrorMessage().contains("不一致"),
            r.getErrorMessage());
    }

    // ===== Iso20022Codec =====

    @Test
    @DisplayName("iso20022：长度前缀 + XML 透传与根元素识别")
    void iso20022_roundTrip() {
        Iso20022Codec codec = new Iso20022Codec(65536, 4);

        String xml = "<pacs.008><GrpHdr>1</GrpHdr></pacs.008>";
        byte[] xmlBytes = xml.getBytes(StandardCharsets.UTF_8);
        ByteBuf buf = Unpooled.buffer();
        buf.writeInt(xmlBytes.length);
        buf.writeBytes(xmlBytes);
        byte[] request = new byte[buf.readableBytes()];
        buf.readBytes(request);
        buf.release();

        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, request);
        assertNotNull(ctx);
        assertEquals(xml, ctx.getPayloadText(), "XML 应整体透传");
        assertEquals("pacs.008", ctx.getHeader("messageType"), "应识别根元素");

        // encode
        ResponseContext resp = new TcpResponseContext().setPayloadText(xml);
        byte[] out = TcpCodecFixtures.encodeOne(codec, resp);
        assertEquals(4 + xmlBytes.length, out.length);
        int len = (out[0] & 0xFF) << 24 | (out[1] & 0xFF) << 16 | (out[2] & 0xFF) << 8 | (out[3] & 0xFF);
        assertEquals(xmlBytes.length, len);
        assertEquals(xml, new String(out, 4, len, StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("iso20022：2 字节长度前缀")
    void iso20022_twoByteLength() {
        Iso20022Codec codec = new Iso20022Codec(65536, 2);

        byte[] xmlBytes = "<a/>".getBytes(StandardCharsets.UTF_8);
        ByteBuf buf = Unpooled.buffer();
        buf.writeShort(xmlBytes.length);
        buf.writeBytes(xmlBytes);
        byte[] request = new byte[buf.readableBytes()];
        buf.readBytes(request);
        buf.release();

        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, request);
        assertNotNull(ctx);
        assertEquals("<a/>", ctx.getPayloadText());
    }

    @Test
    @DisplayName("iso20022：不完整报文返回 null")
    void iso20022_needMoreData() {
        Iso20022Codec codec = new Iso20022Codec(65536, 4);
        assertNull(TcpCodecFixtures.decodeOne(codec, new byte[]{0x00, 0x00}), "长度未齐");
        assertNull(TcpCodecFixtures.decodeOne(codec, new byte[]{0x00, 0x00, 0x00, 0x20, 0x3C}), "body 未齐");
    }

    @Test
    @DisplayName("iso20022：含头时按 body 长度判上限（贴边 body 可解码）")
    void iso20022_includeHeader_boundByBody() {
        Iso20022Codec codec = new Iso20022Codec(10, 4, true);
        ByteBuf buf = Unpooled.buffer();
        buf.writeInt(4 + 10);
        buf.writeBytes(new byte[10]);
        byte[] request = new byte[buf.readableBytes()];
        buf.readBytes(request);
        buf.release();
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, request);
        assertNotNull(ctx, "body 恰等于上限应可解码");
    }

    @Test
    @DisplayName("iso20022：2 字节长度域超出 65535 ⇒ 编码报错（不回绕）")
    void iso20022_twoByteLengthOverflow() {
        Iso20022Codec codec = new Iso20022Codec(1 << 20, 2);
        ByteBuf out = Unpooled.buffer();
        try {
            assertThrows(IllegalArgumentException.class,
                () -> codec.encode(null, new TcpResponseContext().setPayload(new byte[70000]), out));
        } finally {
            out.release();
        }
    }

    @Test
    @DisplayName("iso20022：非 XML 体不产生 messageType 头")
    void iso20022_nonXmlNoMessageType() {
        Iso20022Codec codec = new Iso20022Codec(65536, 4);
        byte[] body = "not-xml-at-all".getBytes(StandardCharsets.UTF_8);
        ByteBuf buf = Unpooled.buffer();
        buf.writeInt(body.length);
        buf.writeBytes(body);
        byte[] request = new byte[buf.readableBytes()];
        buf.readBytes(request);
        buf.release();
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, request);
        assertNotNull(ctx);
        assertNull(ctx.getHeader("messageType"), "非 XML 不应有 messageType");
    }

    @Test
    @DisplayName("iso20022：报文带 <?xml?> 声明时 messageType 取根元素（此前误取 '?xml'）")
    void iso20022_messageTypeSkipsDeclaration() {
        Iso20022Codec codec = new Iso20022Codec(65536, 4);
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><pacs.008><x/></pacs.008>";
        byte[] xb = xml.getBytes(StandardCharsets.UTF_8);
        ByteBuf buf = Unpooled.buffer();
        buf.writeInt(xb.length);
        buf.writeBytes(xb);
        byte[] request = new byte[buf.readableBytes()];
        buf.readBytes(request);
        buf.release();

        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, request);
        assertNotNull(ctx);
        assertEquals("pacs.008", ctx.getHeader("messageType"), "应跳过 XML 声明取根元素");
    }

    @Test
    @DisplayName("iso20022：lengthIncludesHeader=true 往返（长度含 4 字节头自身）")
    void iso20022_lengthIncludesHeader() {
        Iso20022Codec codec = new Iso20022Codec(65536, 4, true);
        String xml = "<pacs.002><OrgnlMsgId>1</OrgnlMsgId></pacs.002>";
        byte[] xmlBytes = xml.getBytes(StandardCharsets.UTF_8);

        ByteBuf buf = Unpooled.buffer();
        buf.writeInt(4 + xmlBytes.length);   // 长度含头
        buf.writeBytes(xmlBytes);
        byte[] request = new byte[buf.readableBytes()];
        buf.readBytes(request);
        buf.release();

        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, request);
        assertNotNull(ctx, "含头长度应可解码");
        assertEquals(xml, ctx.getPayloadText());

        byte[] out = TcpCodecFixtures.encodeOne(codec, new TcpResponseContext().setPayloadText(xml));
        int len = (out[0] & 0xFF) << 24 | (out[1] & 0xFF) << 16 | (out[2] & 0xFF) << 8 | (out[3] & 0xFF);
        assertEquals(4 + xmlBytes.length, len, "编码长度应含头自身");
    }

    @Test
    @DisplayName("iso20022：声明长度超上限 ⇒ 解码报错（不按 needMoreData 死等）")
    void iso20022_invalidLengthRejected() throws Exception {
        Iso20022Codec codec = new Iso20022Codec(10, 4);   // 体上限 10
        byte[] raw = new byte[]{0, 0, 0, 100};            // 声明体长 100 > 10
        TcpProtocolDecoder.DecodeResult r = decodeResult(codec, raw);
        assertFalse(r.isSuccess(), "超上限长度应判失败");
        assertTrue(r.getErrorMessage().contains("Invalid"), r.getErrorMessage());
    }

    @Test
    @DisplayName("iso20022：长度为负（最高位为 1 的极值）⇒ 解码报错（不回绕成正数绕过守卫）")
    void iso20022_negativeLengthRejected() throws Exception {
        Iso20022Codec codec = new Iso20022Codec(65536, 4);
        byte[] raw = new byte[]{(byte) 0x80, 0, 0, 0};    // int 为负
        TcpProtocolDecoder.DecodeResult r = decodeResult(codec, raw);
        assertFalse(r.isSuccess(), "负长度应判失败");
    }

    @Test
    @DisplayName("iso20022：响应体超上限 ⇒ 编码报错（不回绕）")
    void iso20022_oversizeEncodeRejected() {
        Iso20022Codec codec = new Iso20022Codec(4, 4);
        TcpResponseContext resp = new TcpResponseContext();
        resp.setPayload(new byte[5]);   // 5 > 4
        assertThrows(IllegalArgumentException.class,
            () -> codec.encode(null, resp, Unpooled.buffer()));
    }

    @Test
    @DisplayName("iso20022：DOCTYPE + 命名空间前缀 + 自闭合根 ⇒ messageType 取本地名")
    void iso20022_messageType_doctypeNamespaceSelfClosing() {
        Iso20022Codec codec = new Iso20022Codec(65536, 4);
        byte[] xb = "<!DOCTYPE X><ns:Doc/>".getBytes(StandardCharsets.UTF_8);
        ByteBuf buf = Unpooled.buffer();
        buf.writeInt(xb.length);
        buf.writeBytes(xb);
        byte[] req = new byte[buf.readableBytes()];
        buf.readBytes(req);
        buf.release();

        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, req);
        assertNotNull(ctx);
        assertEquals("Doc", ctx.getHeader("messageType"), "应跳过 DOCTYPE、去命名空间前缀与自闭合斜杠");
    }

    // ===== iso8583 编码/解码 输入校验（防御分支） =====

    /** 便捷构造带响应头的 TcpResponseContext。 */
    private static TcpResponseContext isoResp(String... kv) {
        TcpResponseContext r = new TcpResponseContext();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            r.setHeader(kv[i], kv[i + 1]);
        }
        return r;
    }

    @Test
    @DisplayName("iso8583 编码：未定义域 ⇒ 报错（编码侧）")
    void iso8583_encode_undefinedField() {
        Iso8583Codec codec = new Iso8583Codec();
        assertThrows(IllegalArgumentException.class,
            () -> codec.encode(null, isoResp("field5", "x"), Unpooled.buffer()));
    }

    @Test
    @DisplayName("iso8583 编码：LLVAR 超 99 ⇒ 报错")
    void iso8583_encode_llvarTooLong() {
        Iso8583Codec codec = new Iso8583Codec();
        assertThrows(IllegalArgumentException.class,
            () -> codec.encode(null, isoResp("field100", "X".repeat(100)), Unpooled.buffer()));
    }

    @Test
    @DisplayName("iso8583 编码：LLLVAR 超 999 ⇒ 报错")
    void iso8583_encode_lllvarTooLong() {
        Iso8583Codec codec = new Iso8583Codec();
        assertThrows(IllegalArgumentException.class,
            () -> codec.encode(null, isoResp("field60", "X".repeat(1000)), Unpooled.buffer()));
    }

    @Test
    @DisplayName("iso8583 编码：二进制域奇数字长 HEX ⇒ 报错")
    void iso8583_encode_oddHexBinary() {
        Iso8583Codec codec = new Iso8583Codec();
        assertThrows(IllegalArgumentException.class,
            () -> codec.encode(null, isoResp("field52", "ABC"), Unpooled.buffer()));
    }

    @Test
    @DisplayName("iso8583 编码：报文超上限 ⇒ 报错")
    void iso8583_encode_bodyTooLarge() {
        Iso8583Codec codec = new Iso8583Codec(10, 0);   // 体上限 10 字节
        assertThrows(IllegalArgumentException.class,
            () -> codec.encode(null, isoResp("field100", "X".repeat(20)), Unpooled.buffer()));
    }

    @Test
    @DisplayName("iso8583 解码：长度非法 ⇒ error（不按 needMoreData 死等）")
    void iso8583_decode_invalidLength() throws Exception {
        Iso8583Codec codec = new Iso8583Codec();
        byte[] raw = new byte[16];
        raw[1] = 12;                 // length=12 ⇒ bodyLen=10 < 4+8
        TcpProtocolDecoder.DecodeResult r = decodeResult(codec, raw);
        assertFalse(r.isSuccess(), "非法长度应判失败");
        assertTrue(r.getErrorMessage().contains("Invalid"), r.getErrorMessage());
    }

    @Test
    @DisplayName("iso8583 解码：声明次位图但报文体不足 ⇒ error")
    void iso8583_decode_bitmapTooShort() throws Exception {
        Iso8583Codec codec = new Iso8583Codec();
        byte[] raw = new byte[16];
        raw[1] = 14;                 // bodyLen = 12
        raw[4] = '0'; raw[5] = '1'; raw[6] = '0'; raw[7] = '0';  // msgType
        raw[8] = (byte) 0x80;        // 次位图指示位置位 ⇒ 需 16 字节位图，但体仅 12
        TcpProtocolDecoder.DecodeResult r = decodeResult(codec, raw);
        assertFalse(r.isSuccess(), "次位图声明不足应判失败");
    }

    // ===== CodecFactory =====

    @Test
    @DisplayName("CodecFactory：全部类型可创建，未知类型报错")
    void factory_allTypes() {
        assertNotNull(CodecFactory.create("fixed-header", null));
        assertNotNull(CodecFactory.create("length-prefixed", null));
        assertNotNull(CodecFactory.create("delimiter", null));
        assertNotNull(CodecFactory.create("iso8583-raw", java.util.Map.of("lengthBias", 2)));
        assertNotNull(CodecFactory.create("iso8583", null));
        assertNotNull(CodecFactory.create("iso20022", java.util.Map.of("lengthFieldLength", 2)));
        assertThrows(IllegalArgumentException.class, () -> CodecFactory.create("unknown", null));
    }

    @Test
    @DisplayName("iso8583 编码：二进制域非 HEX（偶数字长）⇒ 报错")
    void iso8583_encode_nonHexBinary() {
        Iso8583Codec codec = new Iso8583Codec();
        assertThrows(IllegalArgumentException.class,
            () -> codec.encode(null, isoResp("field52", "ZZZZZZZZ"), Unpooled.buffer()),
            "非 HEX 的二进制域应报错（而非 NumberFormatException 逃逸）");
    }

    @Test
    @DisplayName("iso20022：非法 lengthFieldLength（3）回落 4 字节，往返自洽")
    void iso20022_invalidLengthFieldFallsBackTo4() {
        Iso20022Codec codec = new Iso20022Codec(65536, 3);   // 3 非法 ⇒ 回落 4
        byte[] xb = "<a/>".getBytes(StandardCharsets.UTF_8);
        ByteBuf buf = Unpooled.buffer();
        buf.writeInt(xb.length);   // 4 字节长度域
        buf.writeBytes(xb);
        byte[] req = new byte[buf.readableBytes()];
        buf.readBytes(req);
        buf.release();

        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, req);
        assertNotNull(ctx, "回落 4 字节后应可解码");
        assertEquals("<a/>", ctx.getPayloadText());
    }

    @Test
    @DisplayName("iso20022：根元素带属性 ⇒ messageType 去属性取本地名")
    void iso20022_messageType_withAttributes() {
        Iso20022Codec codec = new Iso20022Codec(65536, 4);
        byte[] xb = "<Doc xmlns=\"x\" ver=\"1\">".getBytes(StandardCharsets.UTF_8);
        ByteBuf buf = Unpooled.buffer();
        buf.writeInt(xb.length);
        buf.writeBytes(xb);
        byte[] req = new byte[buf.readableBytes()];
        buf.readBytes(req);
        buf.release();

        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, req);
        assertNotNull(ctx);
        assertEquals("Doc", ctx.getHeader("messageType"), "应去属性取根本地名");
    }

    @Test
    @DisplayName("iso8583-raw：长度非法（< 头）⇒ error")
    void iso8583raw_invalidLength() throws Exception {
        Iso8583RawCodec codec = new Iso8583RawCodec(65536, 0);
        TcpProtocolDecoder.DecodeResult r = decodeResult(codec, new byte[]{0x00, 0x01, 0x00, 0x00});
        assertFalse(r.isSuccess(), "length=1 ⇒ bodyLen<0，应判失败: " + r.getErrorMessage());
    }

    /** 以 4 字节长度前缀打包 XML 文本。 */
    private static byte[] iso20022Frame(String xml) {
        byte[] xb = xml.getBytes(StandardCharsets.UTF_8);
        ByteBuf buf = Unpooled.buffer();
        buf.writeInt(xb.length);
        buf.writeBytes(xb);
        byte[] out = new byte[buf.readableBytes()];
        buf.readBytes(out);
        buf.release();
        return out;
    }

    @Test
    @DisplayName("iso20022：XML 声明未闭合（无 >）⇒ 不取 messageType、不崩")
    void iso20022_unterminatedDeclaration() {
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(new Iso20022Codec(65536, 4), iso20022Frame("<?xml"));
        assertNotNull(ctx);
        assertNull(ctx.getHeader("messageType"), "声明未闭合不应取到 messageType");
    }

    @Test
    @DisplayName("iso20022：空标签 <> ⇒ 无 messageType、不崩")
    void iso20022_emptyTag() {
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(new Iso20022Codec(65536, 4), iso20022Frame("<>"));
        assertNotNull(ctx);
        assertNull(ctx.getHeader("messageType"), "空标签不应取到 messageType");
    }

    @Test
    @DisplayName("iso8583 解码：声明域数据越界 ⇒ error")
    void iso8583_decodeFieldOutOfBounds() throws Exception {
        byte[] bitmap = new byte[8];
        Iso8583Codec.setBitmapBit(bitmap, 4);   // 只声明域4（定长12），但只给 5 字节
        byte[] msgType = "0100".getBytes(StandardCharsets.US_ASCII);
        int bodyLen = msgType.length + bitmap.length + 5;

        ByteBuf buf = Unpooled.buffer();
        buf.writeShort(2 + bodyLen);            // length 含 TPDU(2) + body
        buf.writeShort(0);                      // tpdu
        buf.writeBytes(msgType);
        buf.writeBytes(bitmap);
        buf.writeBytes("12345".getBytes(StandardCharsets.US_ASCII));
        byte[] raw = new byte[buf.readableBytes()];
        buf.readBytes(raw);
        buf.release();

        TcpProtocolDecoder.DecodeResult r = decodeResult(new Iso8583Codec(), raw);
        assertFalse(r.isSuccess(), "域数据越界应判失败: " + r.getErrorMessage());
    }
}