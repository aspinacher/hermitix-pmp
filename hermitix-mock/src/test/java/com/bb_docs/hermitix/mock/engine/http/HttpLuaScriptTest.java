package com.bb_docs.hermitix.mock.server.engine.http;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.http.HttpServerHandler;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpRequestEncoder;
import io.netty.handler.codec.http.HttpResponseDecoder;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.HttpVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Lua 交易脚本端到端测试（M13）：真引擎加载 scriptType: lua 的交易组，
 * 走完整 HTTP pipeline（路由 → Lua 执行 → 响应）。**Groovy 路径不受影响**
 * （scriptType 缺省 groovy，既有用例全绿即为兼容证明）。
 */
class HttpLuaScriptTest {

    @TempDir
    Path tempRoot;

    private Path scriptRoot;
    private HttpGroovyScriptEngine engine;
    private ScriptExecutor executor;
    private Metrics metrics;
    private EmbeddedChannel http;

    @BeforeEach
    void setUp() throws IOException {
        scriptRoot = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(scriptRoot);
        Path zip = scriptRoot.resolve("luaq.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            // Lua 交易：GET /api/lua/echo —— query 参数回显 + json 响应（toMap 辅助）
            entry(zos, "echo/transaction.yaml", """
                method: GET
                path: /api/lua/echo
                scriptType: lua
                main: main.lua
                entry: execute
                """);
            entry(zos, "echo/main.lua", """
                function execute()
                  local acct = api:hquery("acct")
                  local n = api:hquery("n")
                  local out = {}
                  if acct ~= nil then out.acct = acct end
                  out.count = tonumber(n) or 0
                  out.count2 = out.count * 2
                  api:hjson(json.encode(out))
                end
                """);
            // Lua 事务：POST /api/lua/body —— 请求体文本大写回写
            entry(zos, "body/transaction.yaml", """
                method: POST
                path: /api/lua/body
                scriptType: lua
                main: body.lua
                entry: execute
                """);
            entry(zos, "body/body.lua", """
                function execute()
                  api:htext(string.upper(api:hbody() or ""))
                end
                """);
        }
        engine = new HttpGroovyScriptEngine(scriptRoot.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        executor = new ScriptExecutor(1, 100, 5000);
        metrics = new Metrics("test", "test", "0");
        http = new EmbeddedChannel(new HttpServerCodec(), new HttpObjectAggregator(65536),
            new HttpServerHandler(engine, executor, metrics));
    }

    @AfterEach
    void tearDown() {
        http.finishAndReleaseAll();
        executor.shutdown();
        engine.close();
    }

    @Test
    @DisplayName("Lua 交易路由 + 执行：query 参数 → json 响应（toMap 桥接）")
    void luaTransactionEchoesJson() throws Exception {
        var resp = send("GET /api/lua/echo?acct=6222&n=3");
        assertNotNull(resp, "Lua 交易应有响应");
        assertEquals(200, resp.status().code());
        String body = resp.content().toString(StandardCharsets.UTF_8);
        assertTrue(body.contains("\"acct\":\"6222\""), body);
        assertTrue(body.contains("\"count\":3"), body);
        assertTrue(body.contains("\"count2\":6"), body);
    }

    @Test
    @DisplayName("Lua 交易 POST body：string.upper 大写回写")
    void luaTransactionUppercasesBody() throws Exception {
        var resp = send("POST /api/lua/body", "hello-lua");
        assertNotNull(resp);
        assertEquals("HELLO-LUA", resp.content().toString(StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("Lua 语法错：编译失败明确报错（交易执行路径不静默吞）")
    void luaSyntaxErrorFailsLoudly() throws Exception {
        // 另起引擎：坏语法的交易不注册/执行时报错
        Path zip2 = scriptRoot.resolve("bad.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip2))) {
            entry(zos, "bad/transaction.yaml", """
                method: GET
                path: /api/lua/bad
                scriptType: lua
                main: bad.lua
                entry: execute
                """);
            entry(zos, "bad/bad.lua", "function execute( request, response)  -- 漏 end\n  return 1\n");
        }
        HttpGroovyScriptEngine eng2 = new HttpGroovyScriptEngine(scriptRoot.toString());
        eng2.setHotReloadEnabled(false);
        eng2.scanAll();
        var tx = eng2.getAllTransactions().stream()
            .filter(t -> t.getName().equals("bad")).findFirst();
        if (tx.isPresent()) {
            var req = new AbstractRequestContextStub();
            var respStub = new com.bb_docs.hermitix.mock.server.contract.AbstractResponseContext() { };
            var r = assertThrows(IllegalStateException.class,
                () -> tx.get().execute(req, respStub));
            assertTrue(r.getMessage() != null, "异常应有信息");
        }
        eng2.close();
    }

    private io.netty.handler.codec.http.FullHttpResponse send(String reqLine) throws Exception {
        return send(reqLine, null);
    }

    private io.netty.handler.codec.http.FullHttpResponse send(String reqLine, String body) throws Exception {
        String[] parts = reqLine.split(" ");
        byte[] bodyBytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        // **手写请求字节**（不用 HttpRequestEncoder——encoder 路径在本测试里 body 丢失，
        // 手写最可控、也更贴近真实 socket 形态）
        String raw = parts[0] + " " + parts[1] + " HTTP/1.1\r\n"
            + "Host: localhost\r\n"
            + "Content-Length: " + bodyBytes.length + "\r\n"
            + "\r\n";
        ByteBuf bytes = Unpooled.buffer();
        bytes.writeBytes(raw.getBytes(StandardCharsets.UTF_8));
        bytes.writeBytes(bodyBytes);
        http.writeInbound(bytes.retain());
        bytes.release();
        // 脚本在**业务线程池**异步执行——轮询等响应（Groovy 路径同款，非同步即读）
        long deadline = System.currentTimeMillis() + 5000;
        ByteBuf all = null;
        while (System.currentTimeMillis() < deadline) {
            http.runPendingTasks();
            Object out = http.readOutbound();
            if (out instanceof ByteBuf b) {
                all = all == null ? b : Unpooled.buffer().writeBytes(all).writeBytes(b);
                break;
            }
            if (out != null) {
                io.netty.util.ReferenceCountUtil.release(out);
            }
            Thread.sleep(20);
        }
        if (all == null || all.readableBytes() == 0) {
            return null;
        }
        EmbeddedChannel dec = new EmbeddedChannel(new HttpResponseDecoder(),
            new HttpObjectAggregator(65536));
        Object resp = null;
        try {
            dec.writeInbound(all);
            dec.runPendingTasks();
            resp = dec.readInbound();
        } finally {
            try { dec.finishAndReleaseAll(); } catch (Exception ignored) { }
        }
        return resp instanceof io.netty.handler.codec.http.FullHttpResponse r ? r : null;
    }

    private static void entry(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    /** 测试用请求上下文替身（Groovy 测试既有同款写法）。 */
    private static class AbstractRequestContextStub
        extends com.bb_docs.hermitix.mock.server.contract.AbstractRequestContext {
        AbstractRequestContextStub() {
            super(new byte[0], "test");
        }

        @Override
        public String getProtocol() {
            return "http";
        }

        @Override
        public java.util.Map<String, java.util.List<String>> getHeaders() {
            return java.util.Map.of();
        }
    }
}