package com.bb_docs.hermitix.mock.server.base;

import io.netty.channel.ChannelHandlerContext;

import java.net.InetSocketAddress;

/**
 * Netty 通道工具：从通道提取对端信息（各协议 handler 共用）。
 */
public final class ChannelUtil {

    private ChannelUtil() {
    }

    /**
     * 客户端 IP。
     *
     * <p>连接未解析地址（{@code remoteAddress()} 非 {@link InetSocketAddress}，或 {@code getAddress()} 为 null）
     * 时返回 {@code "unknown"}，不抛 NPE。
     */
    public static String clientIp(ChannelHandlerContext ctx) {
        if (ctx.channel().remoteAddress() instanceof InetSocketAddress addr && addr.getAddress() != null) {
            return addr.getAddress().getHostAddress();
        }
        return "unknown";
    }
}
