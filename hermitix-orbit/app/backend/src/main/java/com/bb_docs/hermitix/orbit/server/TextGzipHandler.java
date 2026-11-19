package com.bb_docs.hermitix.orbit.server;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpHeaderValues;
import io.netty.util.AttributeKey;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.GZIPOutputStream;

/**
 * 文本响应 gzip 压缩（Netty 引擎的出站拦截）——对齐迁移前 Jetty {@code GzipHandler} 的行为口径：
 *
 * <ul>
 *   <li>只压**文本类** MIME（html/css/plain/js/json/svg——图片/字体/zip 本就压过，再压是白费 CPU）；</li>
 *   <li>正文 ≥ 1024 字节才压（太小的头开销反而更大）；</li>
 *   <li>客户端 {@code Accept-Encoding} 带 gzip 才压，压缩后补 {@code Vary: Accept-Encoding}。</li>
 * </ul>
 *
 * <p><b>为什么不用 Netty 自带 {@code HttpContentCompressor}</b>：它对所有响应一律压缩（无 MIME 过滤、
 * 无大小下限），会把图片/字体也压一遍；本平台的响应全部为聚合 {@link FullHttpResponse}（SSE 流式除外，
 * 不压缩），出站处自行按条件压缩最简单且行为可控。压缩用 JDK 自带 {@link GZIPOutputStream}——
 * 每次响应独立实例，无共享状态。</p>
 *
 * <p>实现说明：压缩后**重建**响应对象（Netty 的 {@code FullHttpResponse} 不支持原位替换正文），
 * 头原样带过来，仅改 Content-Encoding / Content-Length / Vary。</p>
 *
 * @author aspinacher
 * @since 2026-11-18
 */
final class TextGzipHandler extends ChannelOutboundHandlerAdapter {

    private static final Logger log = LoggerFactory.getLogger(TextGzipHandler.class);

    /** 请求的 Accept-Encoding 头（由 OrbitNettyHandler 在入站时存入）。 */
    static final AttributeKey<String> ACCEPT_ENCODING =
            AttributeKey.valueOf("orbit-accept-encoding");

    /** 压缩候选的 Content-Type（与迁移前 GzipHandler 的 includedMimeTypes 一致）。 */
    private static final Set<String> COMPRESSIBLE_TYPES = Set.of(
            "text/html", "text/css", "text/plain",
            "text/javascript", "application/javascript",
            "application/json", "image/svg+xml");

    /** 大小下限：小于它的不压。 */
    private static final int MIN_GZIP_SIZE = 1024;

    @Override
    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
        if (msg instanceof FullHttpResponse response && shouldCompress(ctx, response)) {
            ByteBuf compressed = compress(response.content());
            if (compressed != null) {
                response.content().release();
                FullHttpResponse rebuilt = new DefaultFullHttpResponse(
                        response.protocolVersion(), response.status(), compressed);
                rebuilt.headers().setAll(response.headers());
                rebuilt.headers().set(HttpHeaderNames.CONTENT_ENCODING, HttpHeaderValues.GZIP);
                rebuilt.headers().add(HttpHeaderNames.VARY, "Accept-Encoding");
                rebuilt.headers().set(HttpHeaderNames.CONTENT_LENGTH, compressed.readableBytes());
                msg = rebuilt;
            }
        }
        super.write(ctx, msg, promise);
    }

    private boolean shouldCompress(ChannelHandlerContext ctx, FullHttpResponse response) {
        String contentType = response.headers().get(HttpHeaderNames.CONTENT_TYPE);
        if (contentType == null || response.content().readableBytes() < MIN_GZIP_SIZE) {
            return false;
        }
        String mime = contentType.toLowerCase(Locale.ROOT);
        String base = mime.indexOf(';') < 0 ? mime : mime.substring(0, mime.indexOf(';')).trim();
        if (!COMPRESSIBLE_TYPES.contains(base)) {
            return false;
        }
        String accept = ctx.channel().attr(ACCEPT_ENCODING).get();
        return accept != null && accept.toLowerCase(Locale.ROOT).contains("gzip");
    }

    /** 压缩正文；压不小（收益为负）或失败返回 null（原样写出，不影响响应）。 */
    private ByteBuf compress(ByteBuf original) {
        byte[] src = ByteBufUtil.getBytes(original);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(src.length / 2);
             GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            gzip.write(src);
            gzip.finish();
            byte[] compressed = out.toByteArray();
            return compressed.length < src.length ? Unpooled.wrappedBuffer(compressed) : null;
        } catch (Exception ex) {
            log.debug("gzip 压缩失败，按未压缩返回：{}", ex.getMessage());
            return null;
        }
    }
}
