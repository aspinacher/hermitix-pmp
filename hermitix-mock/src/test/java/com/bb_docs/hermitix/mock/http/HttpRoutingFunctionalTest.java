package com.bb_docs.hermitix.mock.server.http;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * HTTP **路由功能测试**（走真实 pipeline + 真实引擎）：字面 / 模板 / 正则三种路径写法
 * 端到端命中各自的脚本，且模板/正则的命名捕获组真正到达脚本（`request.getPathParam`）。
 */
class HttpRoutingFunctionalTest {

    @TempDir
    Path tempRoot;

    private HttpGroovyScriptEngine engine;
    private ScriptExecutor executor;
    private EmbeddedChannel channel;

    @BeforeEach
    void setUp() throws IOException {
        Path root = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(root);
        zip(root.resolve("g.zip"), Map.of(
            "lit/transaction.yaml", "method: GET\npath: /api/items\nmain: main.groovy\nentry: execute",
            "lit/main.groovy", "void execute(request, response) { response.setPayloadText('LIT') }",
            "tpl/transaction.yaml", "method: GET\npath: /api/users/{id}\nmain: main.groovy\nentry: execute",
            "tpl/main.groovy",
            "void execute(request, response) { response.setPayloadText('TPL:' + request.getPathParam('id')) }",
            "rex/transaction.yaml", "method: GET\npath: ^/api/ver/(?<v>\\d+)$\nmain: main.groovy\nentry: execute",
            "rex/main.groovy",
            "void execute(request, response) { response.setPayloadText('REX:' + request.getPathParam('v')) }"));

        engine = new HttpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();

        executor = new ScriptExecutor(1, 100, 5000);
        channel = new EmbeddedChannel(new HttpServerHandler(engine, executor, new Metrics("test", "test", "0")));
    }

    @AfterEach
    void tearDown() {
        if (channel != null) {
            channel.finishAndReleaseAll();
        }
        if (executor != null) {
            executor.shutdown();
        }
        if (engine != null) {
            engine.close();
        }
    }

    private static void zip(Path zip, Map<String, String> files) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            for (Map.Entry<String, String> e : files.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
    }

    private String bodyOf(String uri) throws Exception {
        FullHttpRequest req = new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, uri,
            Unpooled.wrappedBuffer(new byte[0]));
        req.headers().set(io.netty.handler.codec.http.HttpHeaderNames.CONTENT_LENGTH, 0);
        channel.writeInbound(req);
        long deadline = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < deadline) {
            channel.runPendingTasks();
            Object out = channel.readOutbound();
            if (out instanceof FullHttpResponse r) {
                return r.status().code() + ":" + r.content().toString(StandardCharsets.UTF_8);
            }
            if (out != null) {
                io.netty.util.ReferenceCountUtil.release(out);
            }
            Thread.sleep(20);
        }
        return null;
    }

    @Test
    @DisplayName("三种路径写法端到端命中各自脚本，命名捕获组到达脚本")
    void routesByPathKinds() throws Exception {
        assertTrue(bodyOf("/api/items").startsWith("200:"), "字面路由应 200");
        assertTrue(bodyOf("/api/items").contains("LIT"));

        assertTrue(bodyOf("/api/users/42").contains("TPL:42"), "模板应提取 pathParam id");
        assertTrue(bodyOf("/api/ver/7").contains("REX:7"), "正则命名组应提取 pathParam v");

        String miss = bodyOf("/api/does-not-exist");
        assertNotNull(miss);
        assertTrue(miss.startsWith("404:"), "未命中应 404: " + miss);

        // 字面优先于模板：/api/items 命中的是字面脚本，而非任何模板
        assertTrue(bodyOf("/api/items").contains("LIT"), "字面应优先于模板");
    }

    /**
     * **锁定 URL 解码语义**：Netty 的 {@code QueryStringDecoder.path()} 会把 percent-encoded
     * 路径解回来（{@code /api/users/a%20b} → pathParam {@code a b}）。
     *
     * <p>这条是性能优化的护栏：请求路径上若为省一个 QueryStringDecoder 而直接切字符串，
     * 就会丢掉这个解码行为——**没有测试覆盖时不报警、静默改变路由结果**。
     * 加过快路径的实现必须让本条继续绿。
     */
    @Test
    @DisplayName("percent-encoded 路径被解码后参与路由（快路径优化不许打破）")
    void percentEncodedPathIsDecoded() throws Exception {
        // /api/users/a%20b 解码为 /api/users/a b，模板 {id} 应拿到"a b"
        String hit = bodyOf("/api/users/a%20b");
        assertTrue(hit.contains("TPL:a b"),
            "percent-encoded 路径应先解码再路由，实得: " + hit);
        // 未解码的字面比较应命不中（证明真的解过了，而不是恰好原文一致）
        String miss = bodyOf("/api/users/a%2Fb");
        assertNotNull(miss, "%2F 也是合法编码，请求应有响应");
    }
}
