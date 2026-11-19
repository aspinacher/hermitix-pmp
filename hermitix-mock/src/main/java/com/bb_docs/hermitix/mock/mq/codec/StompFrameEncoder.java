package com.bb_docs.hermitix.mock.server.mq.codec;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.MessageToByteEncoder;

/**
 * STOMP 帧编码器：{@link StompFrame} -> 字节（content-length 由 {@link StompFrame#encode()} 按需补）。
 */
public class StompFrameEncoder extends MessageToByteEncoder<StompFrame> {

    @Override
    protected void encode(ChannelHandlerContext ctx, StompFrame frame, ByteBuf out) {
        // 不在此修改 frame：同一帧可能被广播给多个连接并发编码（见 StompFrame.encode 注释）
        out.writeBytes(frame.encode());
    }
}