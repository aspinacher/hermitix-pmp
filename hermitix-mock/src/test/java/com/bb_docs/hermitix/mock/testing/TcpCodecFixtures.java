package com.bb_docs.hermitix.mock.server.testing;

import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import com.bb_docs.hermitix.mock.server.tcp.TcpProtocolDecoderAdapter;
import com.bb_docs.hermitix.mock.server.tcp.TcpProtocolEncoderAdapter;
import com.bb_docs.hermitix.mock.server.tcp.codec.TcpProtocolDecoder;
import com.bb_docs.hermitix.mock.server.tcp.codec.TcpProtocolEncoder;
import com.bb_docs.hermitix.mock.server.tcp.context.TcpRequestContext;
import com.bb_docs.hermitix.mock.server.tcp.context.TcpResponseContext;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;

/**
 * TCP codec 的单帧编解码夹具：把「过一遍 pipeline」压缩成一次调用。
 *
 * <p>为什么抽出来：{@link #decodeOne} 与 {@link #encodeOne} 曾在
 * {@code BankCodecTest} 与 {@code TcpCodecTest} 里各写一份，逐字相同
 * （逐行核对 sha 一致：20 行 / 11 行），无任何实例状态依赖——纯粹是
 * "构造 EmbeddedChannel → 过 pipeline → 取出结果" 这套样板。
 *
 * <p>归到本类而不是 {@code TestFixtures}：它们依赖 Netty 的 EmbeddedChannel
 * 与 TCP codec 适配器，是**协议相关**的，与 {@link TestFixtures} 里那些
 * 通用小工具（freePort / readClassBytes）不是一层。
 */
public final class TcpCodecFixtures {

    private TcpCodecFixtures() {
    }

    /**
     * 用 {@code codec} 解一帧，返回解析出的请求上下文；解不出则返回 {@code null}。
     *
     * <p>中间的 {@code holder + ChannelInboundHandlerAdapter} 是为了把 decoder
     * 产出物从 pipeline 里"接住"——EmbeddedChannel 的 readInbound 只认特定类型，
     * 而我们关心的是 {@link TcpRequestContext}。其余事件照常下传
     * （{@code fireChannelRead}），别吞掉别人的处理。
     */
    public static TcpRequestContext decodeOne(TcpProtocolDecoder codec, byte[] bytes) {
        EmbeddedChannel ch = new EmbeddedChannel(new TcpProtocolDecoderAdapter(codec));
        ByteBuf in = Unpooled.wrappedBuffer(bytes);
        final TcpRequestContext[] holder = {null};
        ch.pipeline().addLast(new ChannelInboundHandlerAdapter() {
            @Override
            public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
                if (msg instanceof TcpRequestContext) {
                    holder[0] = (TcpRequestContext) msg;
                } else {
                    ctx.fireChannelRead(msg);
                }
            }
        });
        ch.writeInbound(in.copy());
        ch.runPendingTasks();
        ch.finishAndReleaseAll();
        in.release();
        return holder[0];
    }

    /**
     * 用 {@code codec} 编一帧，返回写出的字节。
     *
     * <p>注意显式 release：EmbeddedChannel 的出站 ByteBuf 不 release 就是泄漏，
     * 测试里量小看不出来，但这是 Netty 的硬规矩。
     */
    public static byte[] encodeOne(TcpProtocolEncoder codec, ResponseContext response) {
        EmbeddedChannel ch = new EmbeddedChannel(new TcpProtocolEncoderAdapter(codec));
        ch.writeAndFlush(response);
        ch.runPendingTasks();
        ByteBuf out = ch.readOutbound();
        byte[] bytes = new byte[out.readableBytes()];
        out.readBytes(bytes);
        out.release();
        ch.finishAndReleaseAll();
        return bytes;
    }

    /**
     * 便利重载：把字符串当载荷编一帧。
     *
     * <p>原本是各测试类里的一行转调（{@code encodeOne(codec, new TcpResponseContext()
     * .setPayloadText(payload))}）。抽过来省得每个用例都手写那句——
     * 注意它与上面那个构成 **Java 重载**（参数类型不同），调用点写法不变。
     */
    public static byte[] encodeOne(TcpProtocolEncoder codec, String payload) {
        return encodeOne(codec, new TcpResponseContext().setPayloadText(payload));
    }
}
