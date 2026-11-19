package com.bb_docs.hermitix.mock.server.tcp;

import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import com.bb_docs.hermitix.mock.server.tcp.codec.TcpProtocolEncoder;
import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;

/**
 * 编码器适配器，将 TcpProtocolEncoder 集成到 Netty Pipeline。
 */
public class TcpProtocolEncoderAdapter extends ChannelOutboundHandlerAdapter {

    private final TcpProtocolEncoder encoder;

    public TcpProtocolEncoderAdapter(TcpProtocolEncoder encoder) {
        this.encoder = encoder;
    }

    @Override
    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
        if (msg instanceof ResponseContext) {
            ByteBuf out = ctx.alloc().buffer();
            try {
                encoder.encode(ctx, (ResponseContext) msg, out);
                ctx.write(out, promise);
            } catch (Exception e) {
                out.release();
                promise.setFailure(e);
            }
        } else {
            ctx.write(msg, promise);
        }
    }
}