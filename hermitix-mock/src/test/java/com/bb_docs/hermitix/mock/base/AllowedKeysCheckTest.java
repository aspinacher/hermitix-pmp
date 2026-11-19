package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 配置键校验测试（M10，收 K10）：相似键建议、编辑距离、**warn 不拒绝注册**
 * （未知键可能是未来版本新键——只告警不拦截）。
 */
class AllowedKeysCheckTest {

    @Test
    void 相似键建议_大小写不敏感() {
        Set<String> allowed = Set.of("scriptMaxInflight", "main", "entry");
        assertEquals("scriptMaxInflight", AbstractGroovyScriptEngine.suggestKey("scriptMaxInFlight", allowed),
            "大小写形态差异应给出建议");
        assertEquals("main", AbstractGroovyScriptEngine.suggestKey("Main", allowed));
    }

    @Test
    void 相似键建议_编辑距离不超二() {
        Set<String> allowed = Set.of("scriptMaxInflight");
        assertEquals("scriptMaxInflight", AbstractGroovyScriptEngine.suggestKey("scriptMaxInfligth", allowed),
            "相邻字母对调（距离 2）应给出建议");
        assertNull(AbstractGroovyScriptEngine.suggestKey("completely-unrelated", allowed),
            "无关键不强行建议");
    }

    @Test
    void 编辑距离_边界() {
        assertEquals(0, AbstractGroovyScriptEngine.levenshtein("abc", "abc"));
        assertEquals(1, AbstractGroovyScriptEngine.levenshtein("abc", "abd"));
        assertEquals(3, AbstractGroovyScriptEngine.levenshtein("abc", "xyz"));
        assertEquals(2, AbstractGroovyScriptEngine.levenshtein("", "ab"));
        assertEquals(2, AbstractGroovyScriptEngine.levenshtein("ab", ""), "删除两个字符距离 2");
    }

    // ===== 集成：未知键 warn 但交易照常注册可用 =====

    @TempDir
    Path tempRoot;

    private HttpGroovyScriptEngine engine;
    private EmbeddedChannel channel;
    private ScriptExecutor executor;

    @BeforeEach
    void setUp() throws IOException {
        Path scriptRoot = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(scriptRoot);
        Path zip = scriptRoot.resolve("unknownkey.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            entry(zos, "demo/transaction.yaml", """
                method: GET
                path: /api/demo
                main: main.groovy
                entry: execute
                scriptMaxInFlight: 8
                """);
            entry(zos, "demo/main.groovy", "void execute(request, response) { response.text('ok') }");
        }
        engine = new HttpGroovyScriptEngine(scriptRoot.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        executor = new ScriptExecutor(1, 100, 5000);
        channel = new EmbeddedChannel(new com.bb_docs.hermitix.mock.server.http.HttpServerHandler(
            engine, executor, new Metrics("test", "test", "0")));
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

    @Test
    @DisplayName("拼错键（scriptMaxInFlight）只告警：交易仍注册可用（不因校验拦截）")
    void unknownKeyWarnsButTransactionStillWorks() throws Exception {
        channel.writeInbound(new io.netty.handler.codec.http.DefaultFullHttpRequest(
            io.netty.handler.codec.http.HttpVersion.HTTP_1_1,
            io.netty.handler.codec.http.HttpMethod.GET, "/api/demo"));
        io.netty.handler.codec.http.FullHttpResponse resp = awaitOutbound(3000);
        assertNotNull(resp, "未知键不拦截注册，交易应可用");
        assertEquals("ok", resp.content().toString(StandardCharsets.UTF_8));
    }

    private io.netty.handler.codec.http.FullHttpResponse awaitOutbound(long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            channel.runPendingTasks();
            Object out = channel.readOutbound();
            if (out instanceof io.netty.handler.codec.http.FullHttpResponse r) {
                return r;
            }
            Thread.sleep(20);
        }
        return null;
    }

    private static void entry(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
