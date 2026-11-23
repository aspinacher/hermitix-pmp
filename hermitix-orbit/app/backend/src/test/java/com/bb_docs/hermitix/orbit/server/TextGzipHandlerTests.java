package com.bb_docs.hermitix.orbit.server;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpVersion;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Random;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文本响应 gzip 压缩（Netty 出站拦截）的**直接构造**单测：EmbeddedChannel 装
 * {@link TextGzipHandler}，请求侧 Accept-Encoding 由入站属性 {@link TextGzipHandler#ACCEPT_ENCODING}
 * 模拟（生产上由 OrbitNettyHandler 在入站时写入），不启网络。
 *
 * <p>钉住迁移前 Jetty {@code GzipHandler} 的行为口径三条件缺一不压——
 * 客户端要 gzip · MIME 在白名单 · 正文 ≥ 1024；压不小（收益为负）原样写出；
 * 压缩后重建响应（头原样带过来 + Content-Encoding / Vary / Content-Length 三处改写，
 * 正文可解压回原字节）。</p>
 *
 * @author aspinacher
 * @since 2026-11-23
 */
class TextGzipHandlerTests {

    /** 恰好过大小下限的 JSON 正文（26 字段 × 44 字符 = 1144 字节，gzip 后远小于原文）。 */
    private static final String BIG_JSON = ("{\"k\":\"v\",\"pad\":\"" + "p".repeat(26) + "\"}").repeat(26);

    private static EmbeddedChannel channelWithAccept(String acceptEncoding) {
        EmbeddedChannel channel = new EmbeddedChannel(new TextGzipHandler());
        if (acceptEncoding != null) {
            channel.attr(TextGzipHandler.ACCEPT_ENCODING).set(acceptEncoding);
        }
        return channel;
    }

    private static FullHttpResponse response(String contentType, byte[] body) {
        FullHttpResponse response = new DefaultFullHttpResponse(
                HttpVersion.HTTP_1_1, HttpResponseStatus.OK, Unpooled.wrappedBuffer(body));
        if (contentType != null) {
            response.headers().set(HttpHeaderNames.CONTENT_TYPE, contentType);
        }
        response.headers().set(HttpHeaderNames.CONTENT_LENGTH, body.length);
        return response;
    }

    private static FullHttpResponse outbound(EmbeddedChannel channel) {
        Object message = channel.readOutbound();
        assertTrue(message instanceof FullHttpResponse, "出站应为 FullHttpResponse，实际 " + message);
        return (FullHttpResponse) message;
    }

    private static byte[] bytes(FullHttpResponse response) {
        return ByteBufUtil.getBytes(response.content());
    }

    /** 原样写出：同一对象回出站、无 Content-Encoding、正文逐字节不变。 */
    private static void assertPassthrough(EmbeddedChannel channel, FullHttpResponse request, byte[] body) {
        assertTrue(channel.writeOutbound(request), "消息应通过出站管线");
        FullHttpResponse out = outbound(channel);
        assertSame(request, out, "不应压缩（重建）——原响应对象原样写出");
        assertNull(out.headers().get(HttpHeaderNames.CONTENT_ENCODING), "不带压缩头");
        assertArrayEquals(body, bytes(out), "正文逐字节不变");
    }

    @Test
    void compressesBigJsonWhenClientAcceptsGzip() throws Exception {
        byte[] body = BIG_JSON.getBytes("UTF-8");
        EmbeddedChannel channel = channelWithAccept("gzip, deflate, br");
        FullHttpResponse request = response("application/json", body);
        request.headers().set("X-Probe", "keep-me");

        assertTrue(channel.writeOutbound(request), "消息应通过出站管线");
        FullHttpResponse out = outbound(channel);
        assertNotSame(request, out, "压缩后重建响应对象（FullHttpResponse 不支持原位替换正文）");
        assertEquals("gzip", out.headers().get(HttpHeaderNames.CONTENT_ENCODING), "压缩头");
        assertEquals("Accept-Encoding", out.headers().get(HttpHeaderNames.VARY), "补 Vary 头");
        assertEquals(HttpResponseStatus.OK, out.status());
        assertEquals(HttpVersion.HTTP_1_1, out.protocolVersion());
        assertEquals("keep-me", out.headers().get("X-Probe"), "原响应头 setAll 原样带过来");
        byte[] gz = bytes(out);
        assertTrue(gz[0] == 0x1f && gz[1] == (byte) 0x8b, "正文是 gzip 魔数开头");
        assertEquals(gz.length, out.headers().getInt(HttpHeaderNames.CONTENT_LENGTH).intValue(),
                "Content-Length 改写为压缩后长度");
        assertTrue(gz.length < body.length, "本例应压小");
        byte[] restored;
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(gz))) {
            restored = in.readAllBytes();
        }
        assertArrayEquals(body, restored, "压缩正文可解压回原字节");
    }

    @Test
    void charsetParameterDoesNotBlockCompression() throws Exception {
        byte[] body = BIG_JSON.getBytes("UTF-8");
        EmbeddedChannel channel = channelWithAccept("gzip");
        FullHttpResponse request = response("application/json; charset=utf-8", body);
        assertTrue(channel.writeOutbound(request));
        FullHttpResponse out = outbound(channel);
        assertEquals("gzip", out.headers().get(HttpHeaderNames.CONTENT_ENCODING),
                "MIME 取分号前的基型，带 charset 参数照样在白名单");
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(bytes(out)))) {
            assertArrayEquals(body, in.readAllBytes());
        }
    }

    @Test
    void nonCompressibleMimeTypePassesThrough() {
        byte[] body = BIG_JSON.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        EmbeddedChannel channel = channelWithAccept("gzip");
        // 图片本就压过——即使客户端要 gzip、正文够大也不压
        assertPassthrough(channel, response("image/png", body), body);
        assertPassthrough(channel, response("application/zip", body), body);
    }

    @Test
    void clientWithoutGzipAcceptPassesThrough() {
        byte[] body = BIG_JSON.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        // 属性在但不含 gzip（别的压缩名不算）
        assertPassthrough(channelWithAccept("deflate, br"), response("application/json", body), body);
        // 属性不在（入站没存 Accept-Encoding）同样不压
        assertPassthrough(channelWithAccept(null), response("application/json", body), body);
    }

    @Test
    void shortBodyPassesThrough() {
        byte[] body = "{\"code\":0}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        EmbeddedChannel channel = channelWithAccept("gzip");
        // 小于 1024：头开销反而更大，不压
        assertPassthrough(channel, response("application/json", body), body);
    }

    @Test
    void missingContentTypePassesThrough() {
        byte[] body = BIG_JSON.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        EmbeddedChannel channel = channelWithAccept("gzip");
        assertPassthrough(channel, response(null, body), body);
    }

    @Test
    void incompressiblePayloadIsWrittenAsIs() {
        byte[] random = new byte[2048];
        new Random(42).nextBytes(random);
        EmbeddedChannel channel = channelWithAccept("gzip");
        FullHttpResponse request = response("application/json", random);
        assertTrue(channel.writeOutbound(request));
        FullHttpResponse out = outbound(channel);
        assertSame(request, out, "压不小（收益为负）→ compress 返回 null，原样写出");
        assertNull(out.headers().get(HttpHeaderNames.CONTENT_ENCODING));
        assertArrayEquals(random, bytes(out), "随机字节逐字节不变");
    }

    @Test
    void nonHttpResponseMessagesBypassUntouched() {
        EmbeddedChannel channel = channelWithAccept("gzip");
        byte[] payload = "raw-frame-not-http".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(channel.writeOutbound(Unpooled.wrappedBuffer(payload)), "非 FullHttpResponse 原样出站");
        Object message = channel.readOutbound();
        assertArrayEquals(payload, ByteBufUtil.getBytes((io.netty.buffer.ByteBuf) message),
                "非 HTTP 响应不走压缩分支");
        io.netty.util.ReferenceCountUtil.release(message);
    }

    /** 自证：本测试的正文确实过 MIN_GZIP_SIZE 线（1056 > 1024），防用例悄悄失效。 */
    @Test
    void fixtureBodyExceedsMinGzipSize() throws Exception {
        assertTrue(BIG_JSON.getBytes("UTF-8").length >= 1024, "压缩用例正文必须 ≥ 1024（当前 1144）");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(out)) {
            gzip.write(BIG_JSON.getBytes("UTF-8"));
        }
        assertTrue(out.size() < BIG_JSON.getBytes("UTF-8").length, "本例 gzip 应压小");
    }
}
