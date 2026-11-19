package com.bb_docs.hermitix.mock.server.tcp.codec;

import com.bb_docs.hermitix.mock.server.tcp.context.TcpResponseContext;
import com.bb_docs.hermitix.mock.server.testing.TcpCodecFixtures;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SwiftMtCodec 的错误路径补测（2026-11-17，solo 实测 16 行未覆盖）：
 * 无参构造器 / 前缀不全与体不全的 needMoreData / 长度超限 / 块外残留 /
 * 块头非法 / {3:} 用户头 / text 块字段行非法 / 首字段前非字段行 /
 * encode 报文过大与 2 字节长度域超限。
 */
class SwiftMtCodecErrorTest {

    private static final String MT103 = """
        {1:F01BANKBEBBXXXX0000000000}{2:I103BANKCNBJ2U3003}{4:
        :20:REF-1
        :71A:SHA
        -}""";

    /** 完整 MT103（字段齐全，过默认 MT 校验；供无参构造器用例用）。 */
    private static final String FULL_MT103 = """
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
    @DisplayName("无参构造器：默认 maxBody + 4 字节前缀，可正常解码")
    void noArgConstructorWorks() {
        var codec = new SwiftMtCodec();
        assertEquals("swift-mt", codec.getName());
        assertNotNull(TcpCodecFixtures.decodeOne(codec, frame(FULL_MT103, 4)),
            "无参构造的默认参数应可解码标准帧（字段齐全过校验）");
    }

    @Test
    @DisplayName("前缀不全（<4 字节）→ needMoreData")
    void partialPrefixNeedsMoreData() {
        var r = new SwiftMtCodec(65536).decode(null, Unpooled.wrappedBuffer(new byte[2]));
        assertTrue(r.isNeedMoreData(), "前缀不全应等待更多数据");
    }

    @Test
    @DisplayName("长度超限（length > maxBody）→ 明确报错")
    void lengthTooLargeRejected() {
        var codec = new SwiftMtCodec(10);
        String longText = "X".repeat(50);
        var r = codec.decode(null, Unpooled.wrappedBuffer(frame(longText, 4)));
        assertFalse(r.isSuccess() || r.isNeedMoreData(), "超长应判错误");
        assertTrue(r.getErrorMessage().contains("Invalid swift-mt length"), r.getErrorMessage());
    }

    @Test
    @DisplayName("体不全（length 声明比实际多）→ needMoreData")
    void truncatedBodyNeedsMoreData() {
        var codec = new SwiftMtCodec(65536);
        byte[] raw = new byte[14];
        raw[0] = 0; raw[1] = 0; raw[2] = 0; raw[3] = 100;
        for (int i = 4; i < 14; i++) raw[i] = 65;
        var r = codec.decode(null, Unpooled.wrappedBuffer(raw));
        assertTrue(r.isNeedMoreData(), "体不全应等待更多数据");
    }

    @Test
    @DisplayName("块外残留非空白内容 → 结构非法")
    void trailingGarbageRejected() {
        var codec = new SwiftMtCodec(65536);
        var r = codec.decode(null, Unpooled.wrappedBuffer(frame(MT103 + "GARBAGE", 4)));
        assertFalse(r.isSuccess(), "块外残留应判错误");
        assertTrue(r.getErrorMessage().contains("块结构非法"), r.getErrorMessage());
    }

    @Test
    @DisplayName("块头非法（{AB: 非数字块号）→ 明确报错")
    void invalidBlockHeaderRejected() {
        var codec = new SwiftMtCodec(65536);
        var r = codec.decode(null, Unpooled.wrappedBuffer(frame("{AB:junk}", 4)));
        assertFalse(r.isSuccess());
        assertTrue(r.getErrorMessage().contains("块头非法"), r.getErrorMessage());
    }

    @Test
    @DisplayName("{3:} 用户头块：解析出 userHeader 头")
    void userHeaderBlockParsed() {
        var codec = new SwiftMtCodec(65536, 4, false);   // 样本字段不全，关 MT 校验只验块解析
        String withUhid = MT103.replace("{4:", "{3:UHID-001}{4:");
        var ctx = TcpCodecFixtures.decodeOne(codec, frame(withUhid, 4));
        assertNotNull(ctx);
        assertEquals("UHID-001", ctx.getHeader("userHeader"), "{3:} 块内容应进 userHeader 头");
    }

    @Test
    @DisplayName("text 块字段行非法（:20 无第二个冒号）→ 明确报错")
    void malformedFieldLineRejected() {
        var codec = new SwiftMtCodec(65536);
        String bad = "{1:F01BANKBEBBXXXX0000000000}{2:I103BANKCNBJ2U3003}{4:\n:20\n-}";
        var r = codec.decode(null, Unpooled.wrappedBuffer(frame(bad, 4)));
        assertFalse(r.isSuccess());
        assertTrue(r.getErrorMessage().contains("字段行非法"), r.getErrorMessage());
    }

    @Test
    @DisplayName("text 块首字段前出现非字段行 → 明确报错")
    void nonFieldLineBeforeFirstFieldRejected() {
        var codec = new SwiftMtCodec(65536);
        String bad = "{1:F01BANKBEBBXXXX0000000000}{2:I103BANKCNBJ2U3003}{4:\nGARBAGE\n:20:X\n-}";
        var r = codec.decode(null, Unpooled.wrappedBuffer(frame(bad, 4)));
        assertFalse(r.isSuccess());
        assertTrue(r.getErrorMessage().contains("非字段行"), r.getErrorMessage());
    }

    @Test
    @DisplayName("encode 报文超大（> maxBody）→ 明确报错")
    void encodeTooLargeThrows() {
        var codec = new SwiftMtCodec(10);
        var resp = new TcpResponseContext();
        resp.setHeader("field20", "REF-LONGER-THAN-TEN");
        var e = assertThrows(IllegalArgumentException.class,
            () -> codec.encode(null, resp, Unpooled.buffer()));
        assertTrue(e.getMessage().contains("报文过大"), e.getMessage());
    }

    @Test
    @DisplayName("encode 2 字节长度域超限（body > 0xFFFF）→ 明确报错")
    void encodeTwoByteLengthOverflow() {
        var codec = new SwiftMtCodec(70000, 2);
        var resp = new TcpResponseContext();
        resp.setHeader("field70", "X".repeat(66000));
        var e = assertThrows(IllegalArgumentException.class,
            () -> codec.encode(null, resp, Unpooled.buffer()));
        assertTrue(e.getMessage().contains("2 字节长度域"), e.getMessage());
    }
}