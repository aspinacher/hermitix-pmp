package com.bb_docs.hermitix.mock.server.extensions;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.util.CharsetUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link ExtensionHttpHandler} 的**放行语义**守卫。
 *
 * <p>这条是「扩展层挂在 httpServer 管道里」的前提：它只认自己那两条路径，
 * 其它必须原样交回后续 handler。**截走交易路由是这个接法最大的风险**——
 * 症状是交易突然全 404 或响应体变成扩展的 JSON，且只在启用了扩展时才出现。
 *
 * <p>用 {@link EmbeddedChannel}：能直接观察请求是否被传给了下一个 handler。
 */
class ExtensionHttpHandlerPassthroughTest {

    /** 记录是否收到放行过来的请求。 */
    private static final class SpyHandler extends io.netty.channel.ChannelInboundHandlerAdapter {
        FullHttpRequest seen;

        @Override
        public void channelRead(io.netty.channel.ChannelHandlerContext ctx, Object msg) {
            if (msg instanceof FullHttpRequest r) {
                seen = r;
            }
            // 不再往下传（这是管道末端）
        }
    }

    private static FullHttpRequest req(String uri, String body) {
        DefaultFullHttpRequest r = new DefaultFullHttpRequest(
            HttpVersion.HTTP_1_1, HttpMethod.valueOf(
                body == null ? "GET" : "POST"), uri);
        if (body != null) {
            r.content().writeCharSequence(body, CharsetUtil.UTF_8);
        }
        return r;
    }

    /** 建一个带了「 Spy 在扩展 handler 之后」的管道。 */
    private static EmbeddedChannel channelWithSpy(ExtensionLoader loader, SpyHandler spy) {
        EmbeddedChannel ch = new EmbeddedChannel();
        Metrics metrics = new Metrics("httpServer", "test", "0.0.0");
        ScriptExecutor exec = new ScriptExecutor(2, 100, 5000);
        ch.pipeline().addLast("extensions", new ExtensionHttpHandler(loader, exec, metrics));
        ch.pipeline().addLast("spy", spy);
        return ch;
    }

    private static ExtensionLoader emptyLoader() throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("ext-pt");
        return new ExtensionLoader(dir);
    }

    @Test
    @DisplayName("非扩展路径放行给后续 handler（交易路由不被截走）")
    void passesThroughUnknownPaths() throws Exception {
        SpyHandler spy = new SpyHandler();
        EmbeddedChannel ch = channelWithSpy(emptyLoader(), spy);

        ch.writeInbound(req("/pay/query", null));

        assertNotNull(spy.seen, "交易路径必须被放行到后续 handler");
        assertEquals("/pay/query", spy.seen.uri());
        ch.finishAndReleaseAll();
    }

    @Test
    @DisplayName("形状不像扩展调用（没有 /方法名）也放行")
    void passesThroughMalformedShape() throws Exception {
        SpyHandler spy = new SpyHandler();
        EmbeddedChannel ch = channelWithSpy(emptyLoader(), spy);

        ch.writeInbound(req("/justone", null));

        assertNotNull(spy.seen, "只有一段的路径不是扩展调用，放行");
        ch.finishAndReleaseAll();
    }

    @Test
    @DisplayName("路径首段是已上线服务名时才由本层处理（不放行）")
    void handlesOnlyWhenServiceKnown() throws Exception {
        // 空 loader：没有任何已上线服务 ⇒ 任何 /x/y 都该放行
        SpyHandler spy = new SpyHandler();
        EmbeddedChannel ch = channelWithSpy(emptyLoader(), spy);

        ch.writeInbound(req("/com.mybank.Tools/ping", "{\"args\":[]}"));

        assertNotNull(spy.seen, "服务未上线 ⇒ 放行（由交易层去判 404）");
        ch.finishAndReleaseAll();
    }

    @Test
    @DisplayName("放行后的请求体仍完整（不能读坏 body）")
    void passthroughKeepsBodyIntact() throws Exception {
        SpyHandler spy = new SpyHandler();
        EmbeddedChannel ch = channelWithSpy(emptyLoader(), spy);

        ch.writeInbound(req("/pay/query", "{\"account\":\"6222\"}"));

        assertNotNull(spy.seen);
        assertEquals("{\"account\":\"6222\"}",
            spy.seen.content().toString(CharsetUtil.UTF_8),
            "后续 handler 要能读到原始 body");
        ch.finishAndReleaseAll();
    }
}
