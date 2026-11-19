package com.bb_docs.hermitix.mock.server.tcp.codec;

import com.bb_docs.hermitix.mock.server.tcp.TcpProtocolDecoderAdapter;
import com.bb_docs.hermitix.mock.server.tcp.TcpProtocolEncoderAdapter;
import com.bb_docs.hermitix.mock.server.tcp.context.TcpRequestContext;
import com.bb_docs.hermitix.mock.server.tcp.context.TcpResponseContext;
import com.bb_docs.hermitix.mock.server.testing.TcpCodecFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SWIFT MT codec 单测（M02）：真实形态 MT103 样本 round-trip、续行字段、
 * 块结构非法**明确失败**（T-6 语义）、fieldOrder 保序、2/4 字节长度前缀、工厂集成。
 */
class SwiftMtCodecTest {

    /** 真实形态 MT103（跨行续写 :70: 汇款附言）。 */
    private static final String MT103 = """
        {1:F01BANKBEBBXXXX0000000000}{2:I103BANKCNBJ2U3003}{4:
        :20:REF20261112-001
        :23B:CRED
        :32A:261112CNY1500,00
        :50K:/6222020000000000
        ZHANG SAN
        :59:/6222021111000000000
        LI SI
        :70:INVOICE 123
        FEE FOR SERVICE
        :71A:SHA
        -}""";

    /** 以 4 字节长度前缀打包。 */
    private static byte[] frame(String text) {
        return frame(text, 4);
    }

    private static byte[] frame(String text, int lenField) {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[lenField + body.length];
        if (lenField == 2) {
            out[0] = (byte) (body.length >> 8);
            out[1] = (byte) body.length;
        } else {
            out[0] = (byte) (body.length >>> 24);
            out[1] = (byte) (body.length >>> 16);
            out[2] = (byte) (body.length >>> 8);
            out[3] = (byte) body.length;
        }
        System.arraycopy(body, 0, out, lenField, body.length);
        return out;
    }

    @Test
    @DisplayName("MT103 样本解码：messageType/sender/receiver/字段与续行（\\n 连接）")
    void decodeRealShape() throws Exception {
        var r = new SwiftMtCodec(65536).decode(null,
            io.netty.buffer.Unpooled.wrappedBuffer(frame(MT103)));
        if (!r.isSuccess()) {
            fail("真实形态 MT103 应可解码: " + r.getErrorMessage());
        }
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(new SwiftMtCodec(65536), frame(MT103));
        assertNotNull(ctx, "真实形态 MT103 应可解码");
        assertEquals("103", ctx.getHeader("messageType"));
        assertEquals("I", ctx.getHeader("direction"));
        assertEquals("BANKBEBBXXXX", ctx.getHeader("sender"), "{1:} 去 F01 后 12 字符");
        assertEquals("BANKCNBJ2U30", ctx.getHeader("receiver"), "{2:} 方向后 12 字符");
        assertEquals("REF20261112-001", ctx.getHeader("field20"));
        assertEquals("261112CNY1500,00", ctx.getHeader("field32A"));
        assertEquals("INVOICE 123\nFEE FOR SERVICE", ctx.getHeader("field70"), ":70: 续行以 \\n 连接");
        assertEquals("20,23B,32A,50K,59,70,71A", ctx.getHeader("fieldOrder"), "字段出现顺序（编码据此保序）");
    }

    @Test
    @DisplayName("round-trip：decode → encode → decode 一致（fieldOrder 保序）")
    void roundTrip() {
        SwiftMtCodec codec = new SwiftMtCodec(65536);
        TcpRequestContext req = TcpCodecFixtures.decodeOne(codec, frame(MT103));
        assertNotNull(req);

        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("basicHeader", req.getHeader("basicHeader"));
        resp.setHeader("appHeader", "O103BANKCNBJ2U3003");   // 应答为输出方向（direction 由此派生，回读不按入站校验）
        resp.setHeader("direction", "O");
        resp.setHeader("fieldOrder", req.getHeader("fieldOrder"));
        resp.setHeader("field20", "REF20261112-002");
        resp.setHeader("field32A", "261112CNY1,00");
        resp.setHeader("field71A", "SHA");

        byte[] out = TcpCodecFixtures.encodeOne(codec, resp);
        TcpRequestContext again = TcpCodecFixtures.decodeOne(codec, out);
        assertNotNull(again, "编码报文应可再解析");
        assertEquals("103", again.getHeader("messageType"));
        assertEquals("BANKBEBBXXXX", again.getHeader("sender"));
        assertEquals("BANKCNBJ2U30", again.getHeader("receiver"));
        assertEquals("REF20261112-002", again.getHeader("field20"));
        assertEquals("20,32A,71A", again.getHeader("fieldOrder"), "按响应给定的 fieldOrder 保序（无值项跳过）");
    }

    @Test
    @DisplayName("缺 fieldOrder 时按 TAG 字典序重建（确定性）")
    void encodeSortsByTagWithoutOrder() {
        SwiftMtCodec codec = new SwiftMtCodec(65536, 4, false);   // 关校验：应答只回部分字段
        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("field71A", "SHA");
        resp.setHeader("field20", "REF-1");
        byte[] out = TcpCodecFixtures.encodeOne(codec, resp);
        TcpRequestContext again = TcpCodecFixtures.decodeOne(codec, out);
        assertNotNull(again);
        assertEquals("20,71A", again.getHeader("fieldOrder"), "字典序：20 在 71A 前");
    }

    @Test
    @DisplayName("块结构非法：缺 {4:} / 块未闭合 ⇒ 明确失败（不透传脏报文）")
    void invalidStructureFails() throws Exception {
        SwiftMtCodec codec = new SwiftMtCodec(65536);
        // 缺 {4:}
        var r1 = codec.decode(null, io.netty.buffer.Unpooled.wrappedBuffer(
            frame("{1:F01BANKBEBBXXXX0000000000}{2:I103BANKCNBJ2U3003}")));
        assertFalse(r1.isSuccess(), "缺 Text Block 应失败");
        assertTrue(r1.getErrorMessage().contains("{4:}"), r1.getErrorMessage());
        // 块未闭合
        var r2 = codec.decode(null, io.netty.buffer.Unpooled.wrappedBuffer(
            frame("{1:F01BANKBEBBXXXX0000000000}{2:I103BANKCNBJ2U3003{4:\n:20:X")));
        assertFalse(r2.isSuccess(), "块未闭合应失败");
        assertTrue(r2.getErrorMessage().contains("未闭合"), r2.getErrorMessage());
    }

    @Test
    @DisplayName("2 字节长度前缀往返")
    void twoByteLengthPrefix() {
        SwiftMtCodec codec = new SwiftMtCodec(65536, 2);
        byte[] req = frame(MT103, 2);
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, req);
        assertNotNull(ctx, "2 字节长度域应可解码");
        assertEquals("103", ctx.getHeader("messageType"));

        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("field20", "X");
        byte[] out = TcpCodecFixtures.encodeOne(codec, resp);
        int declared = ((out[0] & 0xFF) << 8) | (out[1] & 0xFF);
        assertEquals(out.length - 2, declared, "前 2 字节应为长度域且等于报文体长（4 字节域时前两字节会恒 0）");
    }

    @Test
    @DisplayName("空 text：入站（I）严格校验下明确失败；validate=off 时可解码")
    void emptyTextAndMissingFields() throws Exception {
        String bare = "{1:F01BANKBEBBXXXX0000000000}{2:I103BANKCNBJ2U3003}{4:\n-}";
        // strict（缺省）：103 缺必备字段 ⇒ 明确失败（字段级报错）
        SwiftMtCodec strict = new SwiftMtCodec(65536);
        var r = strict.decode(null, io.netty.buffer.Unpooled.wrappedBuffer(frame(bare)));
        assertFalse(r.isSuccess(), "空 text 的 MT103 在入站校验下应失败");
        assertTrue(r.getErrorMessage().contains("必备字段缺失"), r.getErrorMessage());

        // validate=off：保持 M02 旧行为（透传可解码）
        SwiftMtCodec off = new SwiftMtCodec(65536, 4, false);
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(off, frame(bare));
        assertNotNull(ctx, "validate=off 时空 text 仍可解码");
        assertNull(ctx.getHeader("field20"), "空体无字段");

        // 编码：无任何 fieldN ⇒ 报错
        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("msgType", "103");
        assertThrows(IllegalArgumentException.class,
            () -> strict.encode(null, resp, io.netty.buffer.Unpooled.buffer()));
    }

    @Test
    @DisplayName("MT950 现金对账单：最小合法报文可解码；缺 25 字段明确失败")
    void mt950Validation() throws Exception {
        String ok = """
            {1:F01BANKBEBBXXXX0000000000}{2:I950BANKCNBJ2U3003}{4:
            :20:STM20261112-01
            :25:6222020000000000
            :28C:12345/1
            :60F:C261112CNY0,00
            :62F:C261112CNY1520,40
            -}""";
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(new SwiftMtCodec(65536), frame(ok));
        assertNotNull(ctx, "MT950 核心集齐应可解码");
        assertEquals("950", ctx.getHeader("messageType"));

        String missing25 = """
            {1:F01BANKBEBBXXXX0000000000}{2:I950BANKCNBJ2U3003}{4:
            :20:STM20261112-01
            :28C:12345/1
            :60F:C261112CNY0,00
            :62F:C261112CNY1520,40
            -}""";
        var r = new SwiftMtCodec(65536).decode(null,
            io.netty.buffer.Unpooled.wrappedBuffer(frame(missing25)));
        assertFalse(r.isSuccess(), "缺 25 账号应失败");
        assertTrue(r.getErrorMessage().contains("25"), r.getErrorMessage());
    }

    @Test
    @DisplayName("MT101 汇款请求：最小合法报文可解码；32B 币种金额格式不符失败")
    void mt101Validation() throws Exception {
        String ok = """
            {1:F01BANKBEBBXXXX0000000000}{2:I101BANKCNBJ2U3003}{4:
            :20:REQ20261112-7
            :21:REL001
            :30:261115
            :32B:CNY9800,00
            :50F:/6222020000000000
            ZHANG SAN
            :59:/6222021111000000000
            LI SI
            :71G:OUR
            -}""";
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(new SwiftMtCodec(65536), frame(ok));
        assertNotNull(ctx, "MT101 核心集齐应可解码");
        assertEquals("101", ctx.getHeader("messageType"));

        String badAmount = """
            {1:F01BANKBEBBXXXX0000000000}{2:I101BANKCNBJ2U3003}{4:
            :20:REQ20261112-7
            :21:REL001
            :30:261115
            :32B:CNYNOTANUMBER
            :50F:/6222020000000000
            ZHANG SAN
            :59:/6222021111000000000
            LI SI
            :71G:OUR
            -}""";
        var r = new SwiftMtCodec(65536).decode(null,
            io.netty.buffer.Unpooled.wrappedBuffer(frame(badAmount)));
        assertFalse(r.isSuccess(), "32B 金额非法应失败");
        assertTrue(r.getErrorMessage().contains("32B"), r.getErrorMessage());
    }

    @Test
    @DisplayName("MT300 外汇确认：最小合法报文可解码；缺 87a 失败")
    void mt300Validation() throws Exception {
        String ok = """
            {1:F01BANKBEBBXXXX0000000000}{2:I300BANKCNBJ2U3003}{4:
            :20:FX20261112-1
            :22A:NEWM
            :30T:261112
            :32B:EUR/USD1.250.000,00
            :82A:BANKBEBBX
            :87A:BANKCNBJ2U
            -}""";
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(new SwiftMtCodec(65536), frame(ok));
        assertNotNull(ctx, "MT300 核心集齐应可解码");
        assertEquals("300", ctx.getHeader("messageType"));

        String missing = """
            {1:F01BANKBEBBXXXX0000000000}{2:I300BANKCNBJ2U3003}{4:
            :20:FX20261112-1
            :22A:NEWM
            :30T:261112
            :32B:EUR/USD1.250.000,00
            :82A:BANKBEBBX
            -}""";
        var r = new SwiftMtCodec(65536).decode(null,
            io.netty.buffer.Unpooled.wrappedBuffer(frame(missing)));
        assertFalse(r.isSuccess(), "缺 87a 对手方应失败");
        assertTrue(r.getErrorMessage().contains("87a"), r.getErrorMessage());
    }

    @Test
    @DisplayName("CodecFactory：swift-mt 可创建（2/4 字节长度域），未知类型名单含 swift-mt")
    void factoryIntegration() {
        assertNotNull(CodecFactory.create("swift-mt", null));
        assertNotNull(CodecFactory.create("swift-mt", java.util.Map.of("lengthFieldLength", 2)));
        var e = assertThrows(IllegalArgumentException.class, () -> CodecFactory.create("nope", null));
        assertTrue(e.getMessage().contains("swift-mt"), "合法名单应含新 codec: " + e.getMessage());
    }
}
