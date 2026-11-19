package com.bb_docs.hermitix.mock.server.tcp.codec;

import com.bb_docs.hermitix.mock.server.tcp.context.TcpResponseContext;
import com.bb_docs.hermitix.mock.server.testing.TcpCodecFixtures;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ModbusTcpCodec 的错误路径补测（2026-11-17，solo 实测 18 行未覆盖）：
 * 长度非法 / 半包 needMoreData / fc8 部分诊断（pduLen=3——补测揭出原实现读
 * u16(pdu,3) 越界，修复后应优雅解码）/ fc7 异常状态 / encode 直写 PDU /
 * 缺响应内容与超大报文拒绝 / 便捷组装缺 values 系列 / fc17 校验 / 数值兜底。
 */
class ModbusTcpCodecErrorTest {

    private byte[] frame(int transactionId, int unitId, byte[] pdu) {
        var buf = Unpooled.buffer();
        buf.writeShort(transactionId);
        buf.writeShort(0);
        buf.writeShort(1 + pdu.length);
        buf.writeByte(unitId);
        buf.writeBytes(pdu);
        byte[] out = new byte[buf.readableBytes()];
        buf.readBytes(out);
        buf.release();
        return out;
    }

    private static byte[] pdu(int... bytes) {
        byte[] p = new byte[bytes.length];
        for (int i = 0; i < bytes.length; i++) p[i] = (byte) bytes[i];
        return p;
    }

    @Test
    @DisplayName("getName：modbus-tcp")
    void nameIsModbusTcp() {
        assertEquals("modbus-tcp", new ModbusTcpCodec().getName());
    }

    @Test
    @DisplayName("长度非法（length<2）→ error 而非崩溃")
    void invalidLengthRejected() {
        var codec = new ModbusTcpCodec();
        // MBAP 声明 length=1（Unit+PDU 只 1 字节），但补 2 字节凑足 8 可读
        var buf = Unpooled.buffer();
        buf.writeShort(1); buf.writeShort(0); buf.writeShort(1); buf.writeByte(1); buf.writeByte(0); buf.writeByte(0);
        var r = codec.decode(null, buf);
        assertFalse(r.isSuccess() || r.isNeedMoreData(), "length<2 应判错误");
        assertTrue(r.getErrorMessage().contains("长度非法"), r.getErrorMessage());
    }

    @Test
    @DisplayName("半包：头声明 PDU 比实际多 → needMoreData")
    void truncatedPduNeedsMoreData() {
        var codec = new ModbusTcpCodec();
        var buf = Unpooled.wrappedBuffer(frame(1, 1, pdu(3, 0, 0)));
        // 头声明 length=1+pdu.length=4，但截掉最后 2 字节 PDU
        buf.writerIndex(buf.writerIndex() - 2);
        var r = codec.decode(null, buf);
        assertTrue(r.isNeedMoreData(), "PDU 不全应等待更多数据");
    }

    @Test
    @DisplayName("fc8 部分诊断（pduLen=3）：应优雅解码出 subFunction，不越界")
    void diagnosticRequestPartial() {
        var codec = new ModbusTcpCodec();
        var ctx = TcpCodecFixtures.decodeOne(codec, frame(9, 1, pdu(8, 0, 4)));
        assertNotNull(ctx, "pduLen=3 的 fc8 应可解码（原实现 u16(pdu,3) 越界）");
        assertEquals("8", ctx.getHeader("fc"));
        assertEquals("4", ctx.getHeader("subFunction"), "子功能码应解析");
        assertNull(ctx.getHeader("data"), "数据缺失时不应有 data 头");
    }

    @Test
    @DisplayName("fc7 读异常状态应答：exceptionStatus 头")
    void fc7ExceptionStatus() {
        var codec = new ModbusTcpCodec();
        var ctx = TcpCodecFixtures.decodeOne(codec, frame(2, 1, pdu(7, 5)));
        assertNotNull(ctx);
        assertEquals("5", ctx.getHeader("exceptionStatus"));
    }

    @Test
    @DisplayName("encode 直写 PDU（setPayload）：原样封装 MBAP")
    void encodeRawPduPassthrough() {
        var codec = new ModbusTcpCodec();
        var resp = new TcpResponseContext();
        resp.setHeader("transactionId", "3");
        resp.setHeader("unitId", "2");
        resp.setPayload(pdu(8, 0, 4, 0, 1));
        var out = TcpCodecFixtures.encodeOne(codec, resp);
        assertEquals(6 + 1 + 5, out.length, "MBAP(6)+Unit(1)+PDU(5)");
        assertEquals(8, out[7] & 0xFF, "PDU 原样（fc=8）");
    }

    @Test
    @DisplayName("encode 缺响应内容（无 PDU 无 fc）→ 明确报错")
    void encodeMissingContentThrows() {
        var codec = new ModbusTcpCodec();
        var resp = new TcpResponseContext();
        resp.setHeader("transactionId", "1");
        var e = assertThrows(IllegalArgumentException.class,
            () -> codec.encode(null, resp, Unpooled.buffer()));
        assertTrue(e.getMessage().contains("缺响应内容"), e.getMessage());
    }

    @Test
    @DisplayName("encode 报文超大 → 明确报错")
    void encodeTooLargeThrows() {
        var codec = new ModbusTcpCodec(4);
        var resp = new TcpResponseContext();
        resp.setPayload(new byte[10]);
        var e = assertThrows(IllegalArgumentException.class,
            () -> codec.encode(null, resp, Unpooled.buffer()));
        assertTrue(e.getMessage().contains("报文过大"), e.getMessage());
    }

    @Test
    @DisplayName("便捷组装缺 values：fc3/4、fc1/2、fc5/6 各自明确报错")
    void buildPduMissingValuesThrows() {
        var codec = new ModbusTcpCodec();
        for (String fc : new String[]{"3", "1", "6"}) {
            var resp = new TcpResponseContext();
            resp.setHeader("fc", fc);
            resp.setHeader("address", "0");
            var e = assertThrows(IllegalArgumentException.class,
                () -> codec.encode(null, resp, Unpooled.buffer()),
                "fc=" + fc + " 缺 values 应报错");
            assertTrue(e.getMessage().contains("缺 values"), e.getMessage());
        }
    }

    @Test
    @DisplayName("fc17：缺 deviceId 与 deviceId 超长各自明确报错")
    void fc17DeviceIdChecks() {
        var codec = new ModbusTcpCodec();
        var resp = new TcpResponseContext();
        resp.setHeader("fc", "17");
        var e1 = assertThrows(IllegalArgumentException.class,
            () -> codec.encode(null, resp, Unpooled.buffer()));
        assertTrue(e1.getMessage().contains("缺 deviceId"), e1.getMessage());

        resp.setHeader("deviceId", "X".repeat(254));
        var e2 = assertThrows(IllegalArgumentException.class,
            () -> codec.encode(null, resp, Unpooled.buffer()));
        assertTrue(e2.getMessage().contains("过长"), e2.getMessage());
    }

    @Test
    @DisplayName("数值兜底：非数值 values 按默认 0 处理（NumberFormatException 兜底）")
    void parseNonNegFallsBackOnGarbage() {
        var codec = new ModbusTcpCodec();
        var resp = new TcpResponseContext();
        resp.setHeader("fc", "3");
        resp.setHeader("values", "abc,5");
        var out = TcpCodecFixtures.encodeOne(codec, resp);
        assertEquals(0, ((out[9] & 0xFF) << 8) | (out[10] & 0xFF),
            "非数值应兜底为 0");
        assertEquals(5, ((out[11] & 0xFF) << 8) | (out[12] & 0xFF),
            "正常值不受影响");
    }
}