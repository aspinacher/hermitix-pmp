package com.bb_docs.hermitix.mock.server.kafka;

import java.nio.charset.StandardCharsets;

/**
 * Kafka wire 协议的读写工具（M03a）：请求头解析、响应组装、zigzag varint。
 *
 * <p>帧格式：int32 size + payload；请求 payload = api_key(2) + api_version(2) +
 * correlation_id(4) + client_id(string) + 请求体；响应 payload = correlation_id(4) + 响应体。
 * string = int16 长度 + UTF-8（-1 = null）；数组 = int32 计数 + 元素。
 */
final class KafkaWire {

    private KafkaWire() {
    }

    /** 读 nullable string（int16 长度 + UTF-8；-1 = null）。 */
    static String readString(io.netty.buffer.ByteBuf in) {
        int len = in.readShort();
        return len < 0 ? null : in.readCharSequence(len, StandardCharsets.UTF_8).toString();
    }

    /** 写 nullable string。 */
    static void writeString(io.netty.buffer.ByteBuf out, String s) {
        if (s == null) {
            out.writeShort(-1);
            return;
        }
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        out.writeShort(b.length);
        out.writeBytes(b);
    }

    /** Kafka varint（zigzag 有符号）读取。 */
    static long readVarint(io.netty.buffer.ByteBuf in) {
        long result = 0;
        int shift = 0;
        while (true) {
            byte b = in.readByte();
            result |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                break;
            }
            shift += 7;
            if (shift > 63) {
                throw new IllegalStateException("varint 过长（超过 10 字节）");
            }
        }
        return (result >>> 1) ^ -(result & 1);   // zigzag 解码
    }

    /** Kafka varint（zigzag）写入。 */
    static void writeVarint(io.netty.buffer.ByteBuf out, long v) {
        long encoded = (v << 1) ^ (v >> 63);   // zigzag
        while ((encoded & ~0x7F) != 0) {
            out.writeByte((int) ((encoded & 0x7F) | 0x80));
            encoded >>>= 7;
        }
        out.writeByte((int) encoded);
    }
}
