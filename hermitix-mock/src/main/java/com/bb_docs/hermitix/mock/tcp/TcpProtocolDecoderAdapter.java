package com.bb_docs.hermitix.mock.server.tcp;

import com.bb_docs.hermitix.mock.server.base.ChannelUtil;
import com.bb_docs.hermitix.mock.server.tcp.codec.TcpProtocolDecoder;
import com.bb_docs.hermitix.mock.server.tcp.context.TcpRequestContext;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.ByteToMessageDecoder;

import java.net.InetSocketAddress;
import java.util.Collections;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 解码器适配器，将 TcpProtocolDecoder 集成到 Netty Pipeline。
 *
 * <p>继承 {@link ByteToMessageDecoder} 以获得 **累积（cumulation）**：TCP 是字节流，
 * 一帧可能被拆到多次读（半包），一次读也可能含多帧（粘包）。若直接把原始 ByteBuf 交给
 * 解码器并在每次读后释放，半包的残留字节与粘包的后续帧都会丢——所以这里交给 Netty 累积，
 * 解码器在数据不足时返回 needMoreData（不消费），后续字节到达后自动重试拼接。
 */
public class TcpProtocolDecoderAdapter extends ByteToMessageDecoder {

    private static final Logger log = LoggerFactory.getLogger(TcpProtocolDecoderAdapter.class);

    /** 累积缓冲上限：字节流一直不成帧（长度域谎报巨大 / 只滴不发满）时，别让累积缓冲无界增长耗尽内存。 */
    private static final int MAX_CUMULATION = 16 * 1024 * 1024;

    private final TcpProtocolDecoder decoder;

    public TcpProtocolDecoderAdapter(TcpProtocolDecoder decoder) {
        this.decoder = decoder;
    }

    @Override
    protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) throws Exception {
        TcpProtocolDecoder.DecodeResult result = decoder.decode(ctx, in);
        if (result.isSuccess()) {
            // 解码成功：构建请求上下文并交给下一个 Handler；ByteToMessageDecoder 会自动
            // 丢弃已消费字节并在有剩余时继续调用本方法（粘包 → 多个请求）
            out.add(buildRequestContext(ctx, result));
        } else if (result.isNeedMoreData()) {
            // 「数据不足」用**显式标志**判断（别靠 errorMessage 的字符串字面量——换措辞/中文就误判成致命）。
            // 仅在「未成帧」时才判累积上限，以免一次读里含完整帧 + 一段大分片时误杀完整帧。
            if (in.readableBytes() > MAX_CUMULATION) {
                throw new IllegalStateException("TCP 输入缓冲超过上限（未见完整帧）: " + in.readableBytes());
            }
            // 不消费，等累积到足够字节再由 Netty 重试
        } else {
            // 其余（含**错误消息为空**的失败——此前会被漏掉、既不消费也不关闭 → 卡死 + 缓冲泄漏）按致命处理。
            // 2026-11-18 补 WARN 日志：实测（使用教程/02 SWIFT 联调）发现校验拒绝/长度非法等 decode 错误
            // 在此**静默关连接**——客户端只见超时、服务端零日志，完全不可诊断（教程 02 排障表有此条目）。
            String err = result.getErrorMessage();
            log.warn("TCP 解码失败，关闭连接: codec={}, client={}, localPort={}, 原因={}",
                decoder.getName(), ChannelUtil.clientIp(ctx),
                ctx.channel().localAddress() instanceof InetSocketAddress a ? a.getPort() : -1,
                err == null || err.isBlank() ? "(无错误消息)" : err);
            ctx.close();
        }
    }

    private TcpRequestContext buildRequestContext(ChannelHandlerContext ctx,
                                                   TcpProtocolDecoder.DecodeResult result) {
        // 获取客户端 IP（未解析地址 getAddress() 为 null → 落 "unknown"，别 NPE）
        String clientIp = ChannelUtil.clientIp(ctx);

        // 获取本地端口
        int localPort = -1;
        if (ctx.channel().localAddress() instanceof InetSocketAddress addr) {
            localPort = addr.getPort();
        }

        // 生成连接 ID
        String connectionId = ctx.channel().id().asLongText();

        TcpRequestContext requestContext = new TcpRequestContext(
            result.getPayload(),
            result.getHeaders(),
            Collections.emptyMap(), // TCP 通常无 query params
            Collections.emptyMap(), // path params 由路由策略填充
            clientIp
        );

        // 设置扩展属性
        requestContext.setAttribute("connectionId", connectionId);
        requestContext.setAttribute("localPort", localPort);
        requestContext.setAttribute("channel", ctx.channel());

        return requestContext;
    }
}
