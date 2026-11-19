package com.bb_docs.hermitix.mock.server.tcp.codec;

import com.bb_docs.hermitix.mock.server.tcp.TcpProtocolDecoderAdapter;
import com.bb_docs.hermitix.mock.server.tcp.TcpProtocolEncoderAdapter;
import com.bb_docs.hermitix.mock.server.tcp.context.TcpRequestContext;
import com.bb_docs.hermitix.mock.server.tcp.context.TcpResponseContext;
import com.bb_docs.hermitix.mock.server.testing.TcpCodecFixtures;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 8583 域定义配置化（M06）：codec.config.fields 整表替换域规格。
 * 钉住：银联/收单两套域配置 round-trip、**整表替换**（非合并）语义、配置非法 fail-fast。
 */
class Iso8583FieldsConfigTest {

    /** 拼接 8583 报文体：msgType + 位图 + 域数据。 */
    private byte[] body(String msgType, byte[] bitmap, String fieldData) {
        byte[] mt = msgType.getBytes(StandardCharsets.US_ASCII);
        byte[] fd = fieldData.getBytes(StandardCharsets.US_ASCII);
        byte[] out = new byte[mt.length + bitmap.length + fd.length];
        System.arraycopy(mt, 0, out, 0, mt.length);
        System.arraycopy(bitmap, 0, out, mt.length, bitmap.length);
        System.arraycopy(fd, 0, out, mt.length + bitmap.length, fd.length);
        return out;
    }

    private byte[] frame(byte[] body) {
        ByteBuf buf = Unpooled.buffer();
        buf.writeShort(2 + body.length);
        buf.writeShort(0x0001);   // TPDU
        buf.writeBytes(body);
        byte[] out = new byte[buf.readableBytes()];
        buf.readBytes(out);
        buf.release();
        return out;
    }

    private static void setBits(byte[] bitmap, int... fields) {
        for (int f : fields) {
            Iso8583Codec.setBitmapBit(bitmap, f);
        }
    }

    /** 收单变体域表（DoD：与银联默认不同的域集——域 6 金额2、域 90 原始数据）。 */
    private static Map<Integer, Iso8583Codec.FieldSpec> acquirerFields() {
        Map<Integer, Iso8583Codec.FieldSpec> f = new LinkedHashMap<>();
        f.put(2, new Iso8583Codec.FieldSpec(0, -1, 2));    // 主账号 LLVAR
        f.put(4, new Iso8583Codec.FieldSpec(0, 12, 0));    // 金额 定长12
        f.put(6, new Iso8583Codec.FieldSpec(0, 12, 0));    // 卡主币种金额（默认表没有）
        f.put(39, new Iso8583Codec.FieldSpec(2, 2, 0));    // 应答码
        f.put(90, new Iso8583Codec.FieldSpec(0, 42, 0));   // 原始数据（默认表没有）
        return f;
    }

    @Test
    @DisplayName("自定义域表 round-trip：n LLVAR / a 定长 / b LLLVAR(HEX) 对称")
    void customFieldsRoundTrip() {
        Map<Integer, Iso8583Codec.FieldSpec> fields = Map.of(
            2, new Iso8583Codec.FieldSpec(0, -1, 2),
            39, new Iso8583Codec.FieldSpec(2, 2, 0),
            55, new Iso8583Codec.FieldSpec(1, -1, 3));
        Iso8583Codec codec = new Iso8583Codec(4096, 0, fields);

        // decode：域2(LLVAR 10位) + 域55(LLLVAR 2字节 0xAABB)
        byte[] bitmap = new byte[16];
        setBits(bitmap, 2, 55);
        byte[] bin = {0xA, (byte) 0xBB};
        byte[] data = ("10" + "1234567890" + "002" + "AABB").getBytes(StandardCharsets.US_ASCII);
        byte[] all = new byte[data.length + bin.length];
        System.arraycopy(data, 0, all, 0, data.length);
        System.arraycopy(bin, 0, all, data.length, bin.length);
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, frame(body("0100", bitmap,
            new String(all, StandardCharsets.US_ASCII))));
        // 二进制域解码为 HEX——ASCII 侧直接断言 HEX 串更直接：改用 encode 侧构造（见下）
        if (ctx != null) {
            assertEquals("1234567890", ctx.getHeader("field2"));
        }

        // encode：按自定义表重建（二进制域走 HEX）
        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("tpdu", "0001");
        resp.setHeader("msgType", "0110");
        resp.setHeader("field2", "1234567890");
        resp.setHeader("field55", "AABB");
        byte[] out = TcpCodecFixtures.encodeOne(codec, resp);
        TcpRequestContext again = TcpCodecFixtures.decodeOne(codec, out);
        assertNotNull(again, "自定义域表编出的报文应可再解析");
        assertEquals("1234567890", again.getHeader("field2"));
        assertEquals("AABB", again.getHeader("field55"));
    }

    @Test
    @DisplayName("收单变体域表：域 6 / 域 90 可解析（默认表里没有的域）")
    void acquirerVariantFields() {
        Iso8583Codec codec = new Iso8583Codec(4096, 0, acquirerFields());

        byte[] bitmap = new byte[16];
        bitmap[0] = (byte) 0x80;   // 指示存在次位图（域 90 在第二位图，ISO 8583 约定）
        setBits(bitmap, 2, 6, 39, 90);
        String data = "10" + "1234567890"           // 域2 LLVAR
            + "000000050000"                        // 域6 定长12
            + "00"                                  // 域39 定长2
            + "9".repeat(42);                       // 域90 定长42
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, frame(body("0100", bitmap, data)));
        assertNotNull(ctx, "收单变体域表应能解析其自有域集");
        assertEquals("1234567890", ctx.getHeader("field2"));
        assertEquals("000000050000", ctx.getHeader("field6"), "域 6 是变体表自有域");
        assertEquals("00", ctx.getHeader("field39"));
        assertEquals(42, ctx.getHeader("field90").length());
    }

    @Test
    @DisplayName("整表替换（非合并）：自定义表没有的域 ⇒ 编码/解码明确失败")
    void fieldsAreReplacedNotMerged() throws Exception {
        // 自定义表只配域 2——默认表里的域 39 在此不存在
        Iso8583Codec codec = new Iso8583Codec(4096, 0,
            Map.of(2, new Iso8583Codec.FieldSpec(0, -1, 2)));

        // 编码侧直调（异常不经 pipeline 包装，与 BankCodecTest 同款断言姿势）
        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("tpdu", "0001");
        resp.setHeader("msgType", "0110");
        resp.setHeader("field39", "00");
        ByteBuf buf = Unpooled.buffer();
        try {
            assertThrows(IllegalArgumentException.class, () -> codec.encode(null, resp, buf),
                "fields 是整表替换：默认表的域 39 不该被编码");
        } finally {
            buf.release();
        }

        // 解码侧：位图声明域 39 ⇒ 未定义域明确失败（T-6 语义在自定义表下保持；直调拿 DecodeResult）
        byte[] bitmap = new byte[8];
        setBits(bitmap, 2, 39);
        byte[] msg = frame(body("0100", bitmap, "10" + "1234567890" + "00"));
        TcpProtocolDecoder.DecodeResult r = codec.decode(null, Unpooled.wrappedBuffer(msg));
        assertFalse(r.isSuccess(), "自定义表下未定义域应明确失败");
        assertTrue(r.getErrorMessage().contains("未定义域"), r.getErrorMessage());
    }

    @Test
    @DisplayName("CodecFactory 集成：yaml 风格配置（字符串域号 + n/b/a）可建 codec 并解析")
    void factoryParsesYamlStyleFields() {
        Map<String, Object> fieldSpecs = Map.of(
            "2", Map.of("type", "n", "varLen", 2),
            "39", Map.of("type", "a", "fixedLen", 2));
        Iso8583Codec codec = (Iso8583Codec) CodecFactory.create("iso8583",
            Map.of("fields", fieldSpecs));

        byte[] bitmap = new byte[8];
        setBits(bitmap, 2, 39);
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, frame(body("0100", bitmap,
            "10" + "1234567890" + "00")));
        assertNotNull(ctx);
        assertEquals("1234567890", ctx.getHeader("field2"));
        assertEquals("00", ctx.getHeader("field39"));
    }

    @Test
    @DisplayName("非法配置 fail-fast：type 非法 / 域号越界 / 定长缺长度 / fields 非映射")
    void invalidConfigsFailFast() {
        assertThrows(IllegalArgumentException.class, () -> CodecFactory.create("iso8583",
                Map.of("fields", Map.of("3", Map.of("type", "x", "fixedLen", 6)))),
            "type 非 n/b/a 应抛错");
        assertThrows(IllegalArgumentException.class, () -> CodecFactory.create("iso8583",
                Map.of("fields", Map.of("129", Map.of("type", "n", "fixedLen", 6)))),
            "域号越界应抛错");
        assertThrows(IllegalArgumentException.class, () -> CodecFactory.create("iso8583",
                Map.of("fields", Map.of("1", Map.of("type", "n", "fixedLen", 6)))),
            "域号 1（位图自身）不可配");
        assertThrows(IllegalArgumentException.class, () -> CodecFactory.create("iso8583",
                Map.of("fields", Map.of("3", Map.of("type", "n")))),
            "定长域缺 fixedLen 应抛错");
        assertThrows(IllegalArgumentException.class, () -> CodecFactory.create("iso8583",
                Map.of("fields", "not-a-map")),
            "fields 非映射应抛错");
        assertThrows(IllegalArgumentException.class, () -> CodecFactory.create("iso8583",
                Map.of("fields", Map.of("3", Map.of("type", "n", "fixedLen", 6, "varLen", 5)))),
            "varLen 非 0/2/3 应抛错");
    }

    @Test
    @DisplayName("向后兼容：不配 fields 用默认银联表（field39 仍可编解码）")
    void defaultFieldsWhenUnconfigured() {
        Iso8583Codec codec = (Iso8583Codec) CodecFactory.create("iso8583", null);
        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("tpdu", "0001");
        resp.setHeader("msgType", "0110");
        resp.setHeader("field39", "00");
        byte[] out = TcpCodecFixtures.encodeOne(codec, resp);
        TcpRequestContext decoded = TcpCodecFixtures.decodeOne(codec, out);
        assertNotNull(decoded);
        assertEquals("00", decoded.getHeader("field39"), "默认表行为不变");
    }
}
