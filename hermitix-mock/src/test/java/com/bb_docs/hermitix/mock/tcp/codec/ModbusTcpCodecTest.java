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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Modbus TCP codec 单测（M12）：MBAP 分帧、fc3/6/16 参数解析、
 * 便捷组装应答（读/写单/写多）、非法帧明确失败、工厂集成。
 */
class ModbusTcpCodecTest {

    /** 构造 MBAP 帧：Transaction+Protocol(0)+Length+Unit+PDU。 */
    private byte[] frame(int transactionId, int unitId, byte[] pdu) {
        ByteBuf buf = Unpooled.buffer();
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
        for (int i = 0; i < bytes.length; i++) {
            p[i] = (byte) bytes[i];
        }
        return p;
    }

    @Test
    @DisplayName("fc3 读保持寄存器：请求参数解析（fc/address/quantity）")
    void decodeReadHoldingRegisters() {
        ModbusTcpCodec codec = new ModbusTcpCodec();
        // fc3 addr=0 qty=2
        TcpRequestContext ctx = TcpCodecFixtures.decodeOne(codec, frame(7, 1, pdu(3, 0, 0, 0, 2)));
        assertNotNull(ctx, "fc3 请求应可解码");
        assertEquals("3", ctx.getHeader("fc"));
        assertEquals("0", ctx.getHeader("address"));
        assertEquals("2", ctx.getHeader("quantity"));
        assertEquals("7", ctx.getHeader("transactionId"));
        assertEquals("1", ctx.getHeader("unitId"));
    }

    @Test
    @DisplayName("便捷组装读应答：values 逗号分隔 → fc3+byteCount+寄存器（字节级断言）")
    void encodeReadResponseConvenience() {
        ModbusTcpCodec codec = new ModbusTcpCodec();
        TcpRequestContext req = TcpCodecFixtures.decodeOne(codec, frame(7, 1, pdu(3, 0, 0, 0, 2)));
        assertNotNull(req);

        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("transactionId", "7");
        resp.setHeader("unitId", "1");
        resp.setHeader("fc", "3");
        resp.setHeader("values", "100,200");

        byte[] out = TcpCodecFixtures.encodeOne(codec, resp);
        // MBAP(6)：transactionId=7、protocol=0、length=7、unit=1；PDU(6)：fc=3、byteCount=4、regs=0x0064、0x00C8
        assertEquals(13, out.length, "MBAP(6)+Unit(1)+PDU(6)");
        assertEquals(7, ((out[0] & 0xFF) << 8) | (out[1] & 0xFF));
        assertEquals(0, (out[2] & 0xFF) << 8 | (out[3] & 0xFF), "protocol=0");
        assertEquals(7, ((out[4] & 0xFF) << 8) | (out[5] & 0xFF), "length=Unit(1)+PDU(6)");
        assertEquals(1, out[6] & 0xFF, "unitId");
        assertEquals(3, out[7] & 0xFF, "应答 fc");
        assertEquals(4, out[8] & 0xFF, "byteCount=寄存器数×2");
        assertEquals(100, ((out[9] & 0xFF) << 8) | (out[10] & 0xFF));
        assertEquals(200, ((out[11] & 0xFF) << 8) | (out[12] & 0xFF));
    }

    @Test
    @DisplayName("fc6 写单寄存器：请求 addr/value 解析；便捷应答回显")
    void writeSingleRegister() {
        ModbusTcpCodec codec = new ModbusTcpCodec();
        TcpRequestContext req = TcpCodecFixtures.decodeOne(codec, frame(9, 1, pdu(6, 0, 5, 0x04, 0xD2)));
        assertNotNull(req);
        assertEquals("6", req.getHeader("fc"));
        assertEquals("5", req.getHeader("address"));
        assertEquals("1234", req.getHeader("values"));

        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("transactionId", "9");
        resp.setHeader("unitId", "1");
        resp.setHeader("fc", "6");
        resp.setHeader("address", "5");
        resp.setHeader("values", "1234");
        byte[] out = TcpCodecFixtures.encodeOne(codec, resp);
        TcpRequestContext again = TcpCodecFixtures.decodeOne(codec, out);
        assertNotNull(again);
        assertEquals("6", again.getHeader("fc"));
        assertEquals("5", again.getHeader("address"));
        assertEquals("1234", again.getHeader("values"), "写单应答回显");
    }

    @Test
    @DisplayName("fc16 写多寄存器：请求 addr/qty/byteCount/values 解析；便捷应答 fc+addr+qty")
    void writeMultipleRegisters() {
        ModbusTcpCodec codec = new ModbusTcpCodec();
        // fc16 addr=10 qty=2 byteCount=4 values=11,22
        TcpRequestContext req = TcpCodecFixtures.decodeOne(codec,
            frame(11, 1, pdu(16, 0, 10, 0, 2, 4, 0, 11, 0, 22)));
        assertNotNull(req);
        assertEquals("16", req.getHeader("fc"));
        assertEquals("10", req.getHeader("address"));
        assertEquals("2", req.getHeader("quantity"));
        assertEquals("11,22", req.getHeader("values"));

        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("transactionId", "11");
        resp.setHeader("unitId", "1");
        resp.setHeader("fc", "16");
        resp.setHeader("address", "10");
        resp.setHeader("values", "11,22");
        byte[] out = TcpCodecFixtures.encodeOne(codec, resp);
        TcpRequestContext again = TcpCodecFixtures.decodeOne(codec, out);
        assertNotNull(again);
        assertEquals("16", again.getHeader("fc"));
        assertEquals("10", again.getHeader("address"));
        assertEquals("2", again.getHeader("quantity"), "写多应答含数量");
    }

    @Test
    @DisplayName("非法帧明确失败：协议标识非 0 / 长度非法")
    void invalidFramesFail() throws Exception {
        ModbusTcpCodec codec = new ModbusTcpCodec();
        // 协议标识非 0
        ByteBuf bad1 = Unpooled.buffer();
        bad1.writeShort(1);
        bad1.writeShort(5);   // protocol != 0
        bad1.writeShort(2);
        bad1.writeByte(1);
        bad1.writeByte(3);
        var r1 = codec.decode(null, bad1);
        assertFalse(r1.isSuccess(), "协议标识非 0 应失败");
        assertTrue(r1.getErrorMessage().contains("0"), r1.getErrorMessage());

        // 长度非法（< 2）
        ByteBuf bad2 = Unpooled.buffer();
        bad2.writeShort(1);
        bad2.writeShort(0);
        bad2.writeShort(1);   // length=1 ⇒ pduLen=0 < 1
        bad2.writeByte(1);
        var r2 = codec.decode(null, bad2);
        assertFalse(r2.isSuccess(), "长度非法应失败");
    }

    @Test
    @DisplayName("fc1 读线圈：便捷应答 0/1 → bit-packed（LSB first，字节级断言）")
    void readCoilsBitPacked() {
        ModbusTcpCodec codec = new ModbusTcpCodec();
        TcpRequestContext req = TcpCodecFixtures.decodeOne(codec, frame(3, 1, pdu(1, 0, 0, 0, 10)));
        assertNotNull(req);
        assertEquals("1", req.getHeader("fc"), "fc1 请求按读形态解析");
        assertEquals("0", req.getHeader("address"));
        assertEquals("10", req.getHeader("quantity"));

        // 10 个线圈：1,0,1,0,1,0,1,0,0,1 → byte0=0b01010101=0x55、byte1=0b00000001=0x01
        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("transactionId", "3");
        resp.setHeader("unitId", "1");
        resp.setHeader("fc", "1");
        resp.setHeader("values", "1,0,1,0,1,0,1,0,0,1");
        byte[] out = TcpCodecFixtures.encodeOne(codec, resp);
        // MBAP(6)+Unit(1)+PDU(4)：fc+byteCount=2+2 字节线圈
        assertEquals(11, out.length);
        assertEquals(1, out[7] & 0xFF, "应答 fc=1");
        assertEquals(2, out[8] & 0xFF, "byteCount=(10+7)/8=2");
        assertEquals(0x55, out[9] & 0xFF, "byte0：bit0..7 LSB first");
        assertEquals(0x02, out[10] & 0xFF, "byte1：bit8(=0)+bit9(=1) → 0b0000_0010");

        // 回环解码：应答侧也能解回 0/1
        TcpRequestContext again = TcpCodecFixtures.decodeOne(codec, out);
        assertNotNull(again);
        assertEquals("1,0,1,0,1,0,1,0,0,1,0,0,0,0,0,0", again.getHeader("values"),
            "bit-packed 解回应 8 的整数倍（补齐位为 0）");
    }

    @Test
    @DisplayName("fc15 写多线圈：请求 bit-packed 解析为 0/1；便捷应答 fc+addr+qty")
    void writeMultipleCoils() {
        ModbusTcpCodec codec = new ModbusTcpCodec();
        // fc15 addr=0 qty=10 byteCount=2 data=0x55,0x01（同 readCoils 例的位布局）
        TcpRequestContext req = TcpCodecFixtures.decodeOne(codec,
            frame(5, 1, pdu(15, 0, 0, 0, 10, 2, 0x55, 0x01)));
        assertNotNull(req);
        assertEquals("15", req.getHeader("fc"));
        assertEquals("10", req.getHeader("quantity"));
        assertEquals("1,0,1,0,1,0,1,0,1,0", req.getHeader("values"),
            "data=(0x55,0x01) 解包：bit8..9 = 1,0（byte1=0b10）");

        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("transactionId", "5");
        resp.setHeader("unitId", "1");
        resp.setHeader("fc", "15");
        resp.setHeader("address", "0");
        resp.setHeader("values", "1,0,1,0,1,0,1,0,1,0");
        byte[] out = TcpCodecFixtures.encodeOne(codec, resp);
        TcpRequestContext again = TcpCodecFixtures.decodeOne(codec, out);
        assertNotNull(again);
        assertEquals("15", again.getHeader("fc"));
        assertEquals("0", again.getHeader("address"));
        assertEquals("10", again.getHeader("quantity"), "写多线圈应答含数量");
    }

    @Test
    @DisplayName("fc5 写单线圈：addr/value 解析（0xFF00/0x0000）；便捷应答回显")
    void writeSingleCoil() {
        ModbusTcpCodec codec = new ModbusTcpCodec();
        TcpRequestContext req = TcpCodecFixtures.decodeOne(codec, frame(6, 1, pdu(5, 0, 7, 0xFF, 0x00)));
        assertNotNull(req);
        assertEquals("5", req.getHeader("fc"));
        assertEquals("7", req.getHeader("address"));
        assertEquals("65280", req.getHeader("values"), "0xFF00=65280（on）");

        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("transactionId", "6");
        resp.setHeader("unitId", "1");
        resp.setHeader("fc", "5");
        resp.setHeader("address", "7");
        resp.setHeader("values", "65280");
        byte[] out = TcpCodecFixtures.encodeOne(codec, resp);
        TcpRequestContext again = TcpCodecFixtures.decodeOne(codec, out);
        assertNotNull(again);
        assertEquals("5", again.getHeader("fc"));
        assertEquals("65280", again.getHeader("values"), "写单线圈应答回显");
    }

    @Test
    @DisplayName("fc2 读离散输入：与 fc1 同构（请求解析一致）")
    void readDiscreteInputsSameFormAsCoils() {
        ModbusTcpCodec codec = new ModbusTcpCodec();
        TcpRequestContext req = TcpCodecFixtures.decodeOne(codec, frame(8, 1, pdu(2, 0, 3, 0, 5)));
        assertNotNull(req);
        assertEquals("2", req.getHeader("fc"));
        assertEquals("3", req.getHeader("address"));
        assertEquals("5", req.getHeader("quantity"));
    }

    @Test
    @DisplayName("便捷组装：真正不支持的功能码（fc99）⇒ 报错并给出子集说明")
    void unsupportedFcFails() {
        ModbusTcpCodec codec = new ModbusTcpCodec();
        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("fc", "99");
        ByteBuf buf = Unpooled.buffer();
        try {
            var e = assertThrows(IllegalArgumentException.class,
                () -> codec.encode(null, resp, buf),
                "fc99 便捷组装应报错（提示 setPayload 直写）");
            assertTrue(e.getMessage().contains("setPayload"), e.getMessage());
            assertTrue(e.getMessage().contains("17"), "子集说明应含新加的 fc17: " + e.getMessage());
        } finally {
            buf.release();
        }
    }

    @Test
    @DisplayName("CodecFactory：modbus-tcp 可创建；合法名单含 modbus-tcp")
    void factoryIntegration() {
        assertNotNull(CodecFactory.create("modbus-tcp", null));
        var e = assertThrows(IllegalArgumentException.class, () -> CodecFactory.create("nope", null));
        assertTrue(e.getMessage().contains("modbus-tcp"), "合法名单应含 modbus-tcp: " + e.getMessage());
    }

    @Test
    @DisplayName("fc7 读异常状态：请求仅 fc；应答便捷组装 fc+exceptionStatus（字节级）")
    void decodeAndBuildReadExceptionStatus() {
        ModbusTcpCodec codec = new ModbusTcpCodec();
        TcpRequestContext req = TcpCodecFixtures.decodeOne(codec, frame(7, 1, pdu(7)));
        assertNotNull(req, "fc7 请求应可解码");
        assertEquals("7", req.getHeader("fc"));

        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("fc", "7");
        resp.setHeader("exceptionStatus", "10");
        ByteBuf buf = Unpooled.buffer();
        try {
            codec.encode(null, resp, buf);
            byte[] out = new byte[buf.readableBytes()];
            buf.readBytes(out);
            // MBAP(7)+PDU(2)：fc=7、exceptionStatus=10
            assertEquals(7, out[7] & 0xFF, "应答 fc");
            assertEquals(10, out[8] & 0xFF, "exceptionStatus 应取 header 值");
        } finally {
            buf.release();
        }
    }

    @Test
    @DisplayName("fc8 诊断：请求 fc+subFunction+data 解析；应答便捷组装（字节级）")
    void decodeAndBuildDiagnostics() {
        ModbusTcpCodec codec = new ModbusTcpCodec();
        // fc8 子功能码=0（返回查询计数）、data=0x1234
        TcpRequestContext req = TcpCodecFixtures.decodeOne(codec, frame(9, 1, pdu(8, 0x00, 0x00, 0x12, 0x34)));
        assertNotNull(req, "fc8 请求应可解码");
        assertEquals("8", req.getHeader("fc"));
        assertEquals("0", req.getHeader("subFunction"));
        assertEquals("4660", req.getHeader("data"), "data 十进制值（0x1234）");

        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("fc", "8");
        resp.setHeader("subFunction", "0");
        resp.setHeader("data", "777");
        ByteBuf buf = Unpooled.buffer();
        try {
            codec.encode(null, resp, buf);
            byte[] out = new byte[buf.readableBytes()];
            buf.readBytes(out);
            // MBAP(7)+PDU(5)：fc=8、subFunction=0、data=777
            assertEquals(8, out[7] & 0xFF, "应答 fc");
            assertEquals(0, out[8] & 0xFF, "子功能码高字节");
            assertEquals(0, out[9] & 0xFF, "子功能码低字节");
            int data = ((out[10] & 0xFF) << 8) | (out[11] & 0xFF);
            assertEquals(777, data, "data 应为 777");
        } finally {
            buf.release();
        }
    }

    @Test
    @DisplayName("fc17 报告设备 ID：请求仅 fc；应答便捷组装 fc+byteCount+deviceId（字节级）")
    void decodeAndBuildReportSlaveId() {
        ModbusTcpCodec codec = new ModbusTcpCodec();
        // 设备 ID 应答：fc17 + byteCount=5 + 设备串
        TcpRequestContext req = TcpCodecFixtures.decodeOne(codec,
            frame(11, 1, pdu(17, 5, 72, 69, 82, 77, 49)));
        assertNotNull(req, "fc17 应答应可解码");
        assertEquals("17", req.getHeader("fc"));
        assertEquals(new String(new byte[]{72, 69, 82, 77, 49}, StandardCharsets.US_ASCII),
            req.getHeader("deviceId"));

        TcpResponseContext resp = new TcpResponseContext();
        resp.setHeader("fc", "17");
        resp.setHeader("deviceId", "STUB-01");
        ByteBuf buf = Unpooled.buffer();
        try {
            codec.encode(null, resp, buf);
            byte[] out = new byte[buf.readableBytes()];
            buf.readBytes(out);
            // MBAP(7)+PDU(9)：fc=17、byteCount=7、"STUB-01"
            assertEquals(17, out[7] & 0xFF, "应答 fc");
            assertEquals(7, out[8] & 0xFF, "byteCount 应等于 deviceId 长度");
            assertEquals("STUB-01", new String(out, 9, 7, StandardCharsets.US_ASCII));
        } finally {
            buf.release();
        }
    }
}
