package com.bb_docs.hermitix.mock.server.mqtt;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.ByteToMessageDecoder;

import java.util.List;

/**
 * MQTT 帧解码器（M11）：固定头（type/flags 1 字节）+ **剩余长度 varint**（1-4 字节）+ 剩余。
 *
 * <p>产出 ByteBuf = type/flags 字节 + 剩余字节的粘合（handler 按此解析）。
 * varint 累积超 4 字节 ⇒ {@link IllegalStateException}（协议错误，连接关闭）。
 */
final class MqttFrameDecoder extends ByteToMessageDecoder {

    @Override
    protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {
        if (in.readableBytes() < 2) {
            return;   // 至少 1 字节固定头 + 1 字节剩余长度
        }
        in.markReaderIndex();
        byte header = in.readByte();
        byte[] varintBytes = new byte[4];
        int value = 0;
        int multiplier = 1;
        int i = 0;
        byte digit;
        do {
            if (!in.isReadable()) {
                in.resetReaderIndex();
                return;
            }
            digit = in.readByte();
            varintBytes[i] = digit;
            value += (digit & 0x7F) * multiplier;
            multiplier *= 128;
            i++;
        } while ((digit & 0x80) != 0);
        if (i > 4) {
            throw new IllegalStateException("MQTT 剩余长度 varint 超过 4 字节");
        }
        if (in.readableBytes() < value) {
            in.resetReaderIndex();
            return;
        }
        // frame = 固定头 + 剩余长度 varint + 剩余字节（**保留 varint**——
        // handler 与测试按「完整 MQTT 报文」解析，契约以原始字节形态为准）
        ByteBuf frame = ctx.alloc().buffer(1 + i + value);
        frame.writeByte(header);
        frame.writeBytes(varintBytes, 0, i);
        frame.writeBytes(in, value);
        out.add(frame);
    }
}
