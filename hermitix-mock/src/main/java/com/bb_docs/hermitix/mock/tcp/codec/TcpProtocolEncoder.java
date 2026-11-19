package com.bb_docs.hermitix.mock.server.tcp.codec;

import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;

/**
 * TCP 协议编码器接口。
 * 负责将响应上下文编码为字节流发送。
 */
public interface TcpProtocolEncoder {
    /**
     * 编码器名称，用于配置标识。
     */
    String getName();

    /**
     * 将响应上下文编码写入 ByteBuf。
     *
     * @param ctx       ChannelHandlerContext
     * @param response  响应上下文
     * @param out       输出缓冲区
     * @throws Exception 编码异常
     */
    void encode(ChannelHandlerContext ctx, ResponseContext response, ByteBuf out) throws Exception;
}