package com.bb_docs.hermitix.mock.server.tcp.codec;

import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Modbus TCP 编解码器（M12，《12-模拟完备性与多领域扩展方案》P2 工业扩展起步项）。
 *
 * <p>报文格式（MBAP + PDU，大端序）：Transaction(2) + Protocol(2)=0 + Length(2) + Unit(1) + PDU；
 * Length = Unit(1) + PDU 字节数。
 *
 * <p>功能码子集（语义边界，诚实记录）：
 * <ul>
 *   <li><b>0x03</b> 读保持寄存器：请求 addr(2)+qty(2)；应答 fc+byteCount+寄存器（每寄存器 2 字节）</li>
 *   <li><b>0x04</b> 读输入寄存器：同 0x03 形态</li>
 *   <li><b>0x01 / 0x02</b> 读线圈/离散输入：请求同 fc3/4 形态；应答 fc+byteCount+**bit-packed 线圈状态**（LSB first）</li>
 *   <li><b>0x06</b> 写单寄存器：请求 addr(2)+value(2)；应答**回显请求**</li>
 *   <li><b>0x05</b> 写单线圈：同 0x06 形态（value=0xFF00 on / 0x0000 off）</li>
 *   <li><b>0x10</b> 写多寄存器：请求 addr(2)+qty(2)+byteCount+数据；应答 fc+addr+qty</li>
 *   <li><b>0x0F</b> 写多线圈：请求 addr(2)+qty(2)+byteCount+bit-packed 数据；应答 fc+addr+qty</li>
 *   <li><b>0x07</b> 读异常状态：请求仅 fc；应答 fc+exceptionStatus(1)</li>
 *   <li><b>0x08</b> 诊断：请求/应答均为 fc+subFunction(2)+data(2)（便捷组装按 header 回拼）</li>
 *   <li><b>0x11</b> 报告设备 ID：请求仅 fc；应答 fc+byteCount(1)+deviceId（ASCII，上限 253 字节）</li>
 *   <li>异常应答（0x83/0x90 等）与其它功能码：便捷组装不支持——脚本 setPayload 直写 PDU</li>
 * </ul>
 *
 * <p>decode 后的 headers：{@code transactionId}(数字) / {@code unitId} / {@code fc}(十进制) /
 * {@code address} / {@code quantity} / {@code values}(十进制逗号分隔)；payload = PDU 原始字节
 * （脚本可自行解析，覆盖高级用法）。
 *
 * <p>encode（两档）：① 脚本 setPayload(PDU) 直写——headers 只回 transactionId/unitId；
 * ② **便捷组装**：headers 给 {@code fc} + {@code address} + {@code values}(逗号分隔)——
 * codec 按功能码形态组装应答 PDU（fc3/4: byteCount+寄存器；fc6: 回显；fc10: addr+qty）。
 */
public class ModbusTcpCodec implements TcpProtocolDecoder, TcpProtocolEncoder {

    private final int maxBodyLength;

    public ModbusTcpCodec(int maxBodyLength) {
        this.maxBodyLength = maxBodyLength;
    }

    public ModbusTcpCodec() {
        this(CodecFactory.DEFAULT_MAX_BODY);
    }

    @Override
    public String getName() {
        return "modbus-tcp";
    }

    @Override
    public DecodeResult decode(ChannelHandlerContext ctx, ByteBuf in) {
        // MBAP 头 6 字节（Transaction 2 + Protocol 2 + Length 2）+ Unit 1 + PDU ≥1
        if (in.readableBytes() < 8) {
            return DecodeResult.needMoreData();
        }
        in.markReaderIndex();
        int transactionId = in.readUnsignedShort();
        int protocolId = in.readUnsignedShort();
        int length = in.readUnsignedShort();
        if (protocolId != 0) {
            in.resetReaderIndex();
            return DecodeResult.error("modbus-tc 协议标识须为 0: " + protocolId);
        }
        if (length < 2 || length - 1 > maxBodyLength) {
            in.resetReaderIndex();
            return DecodeResult.error("modbus-tc 长度非法: " + length);
        }
        int pduLen = length - 1;
        if (in.readableBytes() < 1 + pduLen) {
            in.resetReaderIndex();
            return DecodeResult.needMoreData();
        }
        int unitId = in.readUnsignedByte();
        byte[] pdu = new byte[pduLen];
        in.readBytes(pdu);

        Map<String, List<String>> headers = new LinkedHashMap<>();
        headers.put("transactionId", Collections.singletonList(String.valueOf(transactionId)));
        headers.put("unitId", Collections.singletonList(String.valueOf(unitId)));
        headers.put("fc", Collections.singletonList(String.valueOf(pdu[0] & 0xFF)));

        int fc = pdu[0] & 0xFF;
        if (pduLen >= 5 && (fc == 3 || fc == 4 || fc == 1 || fc == 2)) {   // 读（寄存器+线圈）：addr(2)+qty(2)
            headers.put("address", Collections.singletonList(String.valueOf(u16(pdu, 1))));
            headers.put("quantity", Collections.singletonList(String.valueOf(u16(pdu, 3))));
        } else if (pduLen >= 5 && (fc == 6 || fc == 5)) {    // 写单（寄存器/线圈）：addr(2)+value(2)
            headers.put("address", Collections.singletonList(String.valueOf(u16(pdu, 1))));
            headers.put("values", Collections.singletonList(String.valueOf(u16(pdu, 3))));
        } else if (pduLen >= 6 && (fc == 16 || fc == 15)) {  // 写多（寄存器/线圈）请求：addr(2)+qty(2)+byteCount+数据
            headers.put("address", Collections.singletonList(String.valueOf(u16(pdu, 1))));
            int qty = u16(pdu, 3);
            headers.put("quantity", Collections.singletonList(String.valueOf(qty)));
            int byteCount = pdu[5] & 0xFF;
            if (pduLen >= 6 + byteCount) {
                List<String> vals = new ArrayList<>();
                if (fc == 16) {                             // 寄存器：每值 2 字节
                    for (int i = 0; i < qty; i++) {
                        vals.add(String.valueOf(u16(pdu, 6 + i * 2)));
                    }
                } else {                                    // 线圈：bit-packed → 每线圈一 bit（LSB first）
                    for (int i = 0; i < qty; i++) {
                        int bit = (pdu[6 + i / 8] >> (i % 8)) & 1;
                        vals.add(String.valueOf(bit));
                    }
                }
                headers.put("values", Collections.singletonList(String.join(",", vals)));
            }
        } else if (pduLen == 5 && (fc == 16 || fc == 15)) {   // 写多（寄存器/线圈）**应答**：fc(1)+addr(2)+qty(2)
            headers.put("address", Collections.singletonList(String.valueOf(u16(pdu, 1))));
            headers.put("quantity", Collections.singletonList(String.valueOf(u16(pdu, 3))));
        } else if (pduLen >= 3 && fc == 8) {                 // 诊断：fc(1)+子功能码(2)＋数据(2，齐了才解析——
            //   3 字节的残缺请求此前直接 u16(pdu,3) 越界（补测实测 AIOOBE），现优雅解码
            headers.put("subFunction", Collections.singletonList(String.valueOf(u16(pdu, 1))));
            if (pduLen >= 5) {
                headers.put("data", Collections.singletonList(String.valueOf(u16(pdu, 3))));
            }
        } else if (pduLen == 2 && fc == 7) {                 // 读异常状态应答：fc(1)+状态(1)
            headers.put("exceptionStatus", Collections.singletonList(String.valueOf(pdu[1] & 0xFF)));
        } else if (pduLen >= 2 && fc == 17) {                // 报告设备 ID 应答：fc(1)+byteCount(1)+设备ID(+可选厂商/型号/版本)
            int bc17 = pdu[1] & 0xFF;
            headers.put("deviceId", Collections.singletonList(new String(pdu, 2, Math.min(bc17, Math.max(0, pduLen - 2)), java.nio.charset.StandardCharsets.US_ASCII)));
        } else if (pduLen >= 2 && (fc == 1 || fc == 2)) {   // 读线圈**应答**：fc(1)+byteCount(1)+bit-packed
            int byteCount = pdu[1] & 0xFF;
            if (pduLen >= 2 + byteCount) {
                List<String> vals = new ArrayList<>();
                int qty = byteCount * 8;
                for (int i = 0; i < qty; i++) {
                    vals.add(String.valueOf((pdu[2 + i / 8] >> (i % 8)) & 1));
                }
                headers.put("values", Collections.singletonList(String.join(",", vals)));
            }
        }
        return DecodeResult.success(headers, pdu);
    }

    @Override
    public void encode(ChannelHandlerContext ctx, ResponseContext response, ByteBuf out) {
        Map<String, String> h = response.getHeaders();
        int transactionId = parseNonNeg(h.get("transactionId"), 0);
        int unitId = parseNonNeg(h.get("unitId"), 1);
        String fcStr = h.get("fc");

        byte[] pdu;
        byte[] raw = response.getResponseBytes();
        if (raw != null && raw.length > 0) {
            pdu = raw;   // ① 脚本直写 PDU（高级用法：异常应答/非子集功能码）
        } else if (fcStr != null) {
            pdu = buildPdu(parseNonNeg(fcStr, 0), h);   // ② 便捷组装
        } else {
            throw new IllegalArgumentException(
                "modbus-tc 编码缺响应内容：请给 fc+address+values（便捷组装）或 setPayload(PDU) 直写");
        }
        if (pdu.length + 1 > maxBodyLength) {
            throw new IllegalArgumentException("modbus-tc 报文过大: " + (pdu.length + 1));
        }
        out.writeShort(transactionId);
        out.writeShort(0);                       // Protocol=0
        out.writeShort(1 + pdu.length);          // Length = Unit + PDU
        out.writeByte(unitId & 0xFF);
        out.writeBytes(pdu);
    }

    /**
     * 便捷组装应答 PDU：fc3/4 读应答 = fc+byteCount+寄存器；fc1/2 = fc+byteCount+bit-packed；
     * fc5/6 = addr+value 回显；fc15/16 = fc+addr+qty。values 取自响应头（逗号分隔十进制；
     * 线圈为 0/1；写单取首个）。
     */
    private static byte[] buildPdu(int fc, Map<String, String> h) {
        int addr = parseNonNeg(h.get("address"), 0);
        List<Integer> values = new ArrayList<>();
        String vs = h.get("values");
        if (vs != null && !vs.isBlank()) {
            for (String v : vs.split(",")) {
                values.add(parseNonNeg(v.trim(), 0));
            }
        }
        switch (fc) {
            case 3:
            case 4: {
                if (values.isEmpty()) {
                    throw new IllegalArgumentException("modbus-tc 读应答缺 values（逗号分隔寄存器值）");
                }
                byte[] pdu = new byte[2 + values.size() * 2];
                pdu[0] = (byte) fc;
                pdu[1] = (byte) (values.size() * 2);
                for (int i = 0; i < values.size(); i++) {
                    put16(pdu, 2 + i * 2, values.get(i));
                }
                return pdu;
            }
            case 1:
            case 2: {
                if (values.isEmpty()) {
                    throw new IllegalArgumentException("modbus-tc 读线圈应答缺 values（逗号分隔 0/1）");
                }
                int byteCount = (values.size() + 7) / 8;
                byte[] pdu = new byte[2 + byteCount];
                pdu[0] = (byte) fc;
                pdu[1] = (byte) byteCount;
                for (int i = 0; i < values.size(); i++) {
                    if (values.get(i) != 0) {
                        pdu[2 + i / 8] |= (byte) (1 << (i % 8));   // LSB first
                    }
                }
                return pdu;
            }
            case 5:
            case 6: {
                if (values.isEmpty()) {
                    throw new IllegalArgumentException("modbus-tc 写单应答缺 values（回显值）");
                }
                byte[] pdu = new byte[5];
                pdu[0] = (byte) fc;
                put16(pdu, 1, addr);
                put16(pdu, 3, values.get(0));
                return pdu;
            }
            case 15:
            case 16: {
                byte[] pdu = new byte[5];
                pdu[0] = (byte) fc;
                put16(pdu, 1, addr);
                put16(pdu, 3, values.size());
                return pdu;
            }
            case 7: {
                byte[] pdu7 = new byte[2];
                pdu7[0] = (byte) fc;
                pdu7[1] = (byte) parseNonNeg(h.get("exceptionStatus"), 0);
                return pdu7;
            }
            case 8: {
                byte[] pdu8 = new byte[5];
                pdu8[0] = (byte) fc;
                put16(pdu8, 1, parseNonNeg(h.get("subFunction"), 0));
                put16(pdu8, 3, parseNonNeg(h.get("data"), 0));
                return pdu8;
            }
            case 17: {
                String id = h.get("deviceId");
                if (id == null || id.isBlank()) {
                    throw new IllegalArgumentException("modbus-tc 报告设备 ID 应答缺 deviceId");
                }
                byte[] idBytes = id.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
                if (idBytes.length > 253) {
                    throw new IllegalArgumentException("modbus-tc deviceId 过长（Modbus 上限 253 字节）: " + idBytes.length);
                }
                byte[] pdu17 = new byte[2 + idBytes.length];
                pdu17[0] = (byte) fc;
                pdu17[1] = (byte) idBytes.length;
                System.arraycopy(idBytes, 0, pdu17, 2, idBytes.length);
                return pdu17;
            }
            default:
                throw new IllegalArgumentException(
                    "modbus-tc 便捷组装仅支持 fc 1/2/3/4/5/6/7/8/15/16/17（其它功能码请 setPayload 直写 PDU）: " + fc);
        }
    }

    private static int u16(byte[] b, int off) {
        return ((b[off] & 0xFF) << 8) | (b[off + 1] & 0xFF);
    }

    private static void put16(byte[] b, int off, int v) {
        b[off] = (byte) ((v >>> 8) & 0xFF);
        b[off + 1] = (byte) (v & 0xFF);
    }

    private static int parseNonNeg(String s, int def) {
        if (s == null || s.isBlank()) {
            return def;
        }
        try {
            int v = Integer.parseInt(s.trim());
            return v >= 0 ? v : def;
        } catch (NumberFormatException e) {
            return def;
        }
    }
}
