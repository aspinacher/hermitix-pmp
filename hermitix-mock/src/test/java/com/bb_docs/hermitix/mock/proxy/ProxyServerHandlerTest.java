package com.bb_docs.hermitix.mock.server.proxy;

import com.bb_docs.hermitix.mock.server.base.Metrics;
import com.bb_docs.hermitix.mock.server.base.ScriptExecutor;
import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyTransaction;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponse;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.util.CharsetUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 代理挡板 pipeline 单测（EmbeddedChannel）：未命中/命中/无上游时的回包形态与埋点配对。
 *
 * <p>转发路径要真实上游，故在集成测试里验（见 ProxyIntegrationTest）；这里只验
 * 「不需要上游」的分支，确保其不因接线错误而挂住或静默。
 */
class ProxyServerHandlerTest {

    @TempDir
    Path tempRoot;

    private ProxyGroovyScriptEngine engine() throws Exception {
        Path root = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(root);
        ProxyGroovyScriptEngine e = new ProxyGroovyScriptEngine(root.toString());
        e.setHotReloadEnabled(false);
        return e;
    }

    private EmbeddedChannel channel(ProxyGroovyScriptEngine engine) {
        return new EmbeddedChannel(new ProxyServerHandler(engine,
            new ScriptExecutor(2, 10, 5000), new Metrics("proxyServer", "test", "0")));
    }

    private DefaultFullHttpRequest get(String uri) {
        return new DefaultFullHttpRequest(HttpVersion.HTTP_1_1, HttpMethod.GET, uri);
    }

/** 业务池是异步的：轮询等响应到来（上限 3s），避免与线程调度赛跑。 */
    private io.netty.handler.codec.http.HttpResponse awaitResponse(
            io.netty.channel.embedded.EmbeddedChannel ch) {
        long end = System.currentTimeMillis() + 3000;
        while (System.currentTimeMillis() < end) {
            var resp = ch.readOutbound();
            if (resp != null) {
                return (io.netty.handler.codec.http.HttpResponse) resp;
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return null;
    }

    @Test
    @DisplayName("未命中交易 → 404，且不抛异常/不挂住")
    void noRouteReturns404() throws Exception {
        EmbeddedChannel ch = channel(engine());
        ch.writeInbound(get("/nope"));
        HttpResponse resp = awaitResponse(ch);
        assertNotNull(resp, "应有响应");
        assertEquals(404, resp.status().code());
        ch.finishAndReleaseAll();
    }

    @Test
    @DisplayName("命中且无上游（纯观测）→ 200 observe-only")
    void observeOnlyReturns200() throws Exception {
        ProxyGroovyScriptEngine engine = engine();
        // 手工注册一个交易（绕开 zip：直接注册到组里）
        registerTx(engine, "g", "obs", "GET", "/api/obs", null);

        EmbeddedChannel ch = channel(engine);
        ch.writeInbound(get("/api/obs"));
        HttpResponse resp = awaitResponse(ch);
        assertNotNull(resp, "应有响应");
        assertEquals(200, resp.status().code());
        ch.finishAndReleaseAll();
    }

    @Test
    @DisplayName("在途埋点配对：每个请求都有 begin/end，不泄漏 inFlight")
    void metricsBalanced() throws Exception {
        ProxyGroovyScriptEngine engine = engine();
        registerTx(engine, "g", "obs2", "GET", "/api/obs2", null);
        Metrics m = new Metrics("proxyServer", "test", "0");
        EmbeddedChannel ch = new EmbeddedChannel(new ProxyServerHandler(engine,
            new ScriptExecutor(2, 10, 5000), m));

        long before = m.inFlight();
        for (int i = 0; i < 3; i++) {
            ch.writeInbound(get("/api/obs2"));
            assertNotNull(awaitResponse(ch), "第 " + i + " 次应有响应");
        }
        ch.writeInbound(get("/no-route"));
        assertNotNull(awaitResponse(ch), "未命中也应有响应");

        assertEquals(before, m.inFlight(), "全部路径都应配对 end，在途数不回落到原值即为泄漏");
        assertTrue(m.requests() >= 4, "应记录 4 次请求");
        ch.finishAndReleaseAll();
    }

    /** 直接往引擎注册一个交易（不走 zip 打包，测试更直接）。 */
    private com.bb_docs.hermitix.mock.server.base.Group registerTx(
            ProxyGroovyScriptEngine engine, String groupName, String txName,
            String method, String path,
            com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine.Upstream upstream)
            throws Exception {
        Path dir = Files.createDirectories(tempRoot.resolve("reg").resolve(groupName).resolve(txName));
        var group = new com.bb_docs.hermitix.mock.server.base.Group(
            groupName, new groovy.lang.GroovyClassLoader(), dir);
        var tx = new ProxyTransaction(group, txName, dir, "main.groovy", "execute",
            method, path, upstream, true, null, null);
        group.transactions.put(txName, tx);
        // 挂到引擎内部 groups 表（反射：engine.allGroups() 返回的是内部集合）
        var f = com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine.class
            .getDeclaredField("groups");
        f.setAccessible(true);
        @SuppressWarnings("unchecked")
        var groups = (java.util.concurrent.ConcurrentHashMap<String,
            com.bb_docs.hermitix.mock.server.base.Group>) f.get(engine);
        groups.put(groupName, group);
        return group;
    }
}
