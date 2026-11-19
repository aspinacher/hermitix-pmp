package com.bb_docs.hermitix.mock.server.proxy;

import com.bb_docs.hermitix.mock.server.base.MatchResult;
import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine.Upstream;
import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyTransaction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.ZipFixtures;
import com.bb_docs.hermitix.mock.server.testing.TxFixtures;

/**
 * 代理引擎：路由匹配（method+path/通配）与 upstream/record 配置解析（两级缺省）。
 */
class ProxyGroovyScriptEngineTest {

    @TempDir
    Path tempRoot;

    private Path root() throws IOException {
        Path r = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(r);
        return r;
    }

    @Test
    @DisplayName("method + path 精确匹配；method 不符不命中")
    void matchesMethodAndPath() throws IOException {
        Path root = root();
        TxFixtures.writeTx(root, "g", "ping", """
            method: GET
            path: /api/ping
            upstream:
              host: 127.0.0.1
              port: 8080
            main: main.groovy
            entry: execute
            """);
        ZipFixtures.zipGroup(root, "g", "ping");

        ProxyGroovyScriptEngine engine = new ProxyGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();

        assertNotNull(engine.matchRequest("GET", "/api/ping"), "GET /api/ping 应命中");
        assertNull(engine.matchRequest("POST", "/api/ping"), "method 不符不应命中");
        assertNull(engine.matchRequest("GET", "/api/other"), "path 不符不应命中");
    }

    @Test
    @DisplayName("method 为 * 时作通配兜底")
    void wildcardMethodFallback() throws IOException {
        Path root = root();
        TxFixtures.writeTx(root, "g", "any", """
            method: "*"
            path: /api/any
            main: main.groovy
            entry: execute
            """);
        ZipFixtures.zipGroup(root, "g", "any");

        ProxyGroovyScriptEngine engine = new ProxyGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();

        assertNotNull(engine.matchRequest("POST", "/api/any"), "通配 method 应命中任意 method");
        assertNotNull(engine.matchRequest("DELETE", "/api/any"), "通配 method 应命中任意 method");
    }

    @Test
    @DisplayName("upstream 两级缺省：交易级 > 全局默认；两级皆无 = 纯观测")
    void upstreamTwoLevelDefault() throws IOException {
        Path root = root();
        // 交易 A：显式 upstream；交易 B：不配（吃全局默认）
        TxFixtures.writeTx(root, "g", "withexp", """
            method: GET
            path: /api/a
            upstream:
              host: 10.0.0.1
              port: 9001
            main: main.groovy
            entry: execute
            """);
        TxFixtures.writeTx(root, "g", "nodef", """
            method: GET
            path: /api/b
            main: main.groovy
            entry: execute
            """);
        ZipFixtures.zipGroup(root, "g", "withexp", "nodef");

        ProxyGroovyScriptEngine engine = new ProxyGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();

        MatchResult a = engine.matchRequest("GET", "/api/a");
        MatchResult b = engine.matchRequest("GET", "/api/b");
        assertNotNull(a);
        assertNotNull(b);

        ProxyTransaction ta = (ProxyTransaction) a.transaction();
        ProxyTransaction tb = (ProxyTransaction) b.transaction();
        assertEquals("10.0.0.1", ta.upstream.host(), "交易级 upstream 优先");
        assertNull(tb.upstream, "未配全局默认时应为纯观测（null）");

        // 注入全局默认后重建：B 应拿到默认上游
        engine.setDefaultUpstream(new Upstream("http", "127.0.0.1", 8080, 3000, 10000));
        engine.close();   // 清缓存迫使下次 scanAll 重建
        engine.scanAll();
        ProxyTransaction tb2 = (ProxyTransaction) engine.matchRequest("GET", "/api/b").transaction();
        assertNotNull(tb2.upstream, "注入全局默认后应取到上游");
        assertEquals("127.0.0.1", tb2.upstream.host());
    }

    @Test
    @DisplayName("host:port 简写可解析；缺 port 的非法配置该交易不加载")
    void upstreamShorthandAndInvalid() throws IOException {
        assertEquals(9002,
            ProxyGroovyScriptEngine.parseUpstream(Map.of("host", "10.1.2.3:9002")).port(),
            "host:port 简写应解析出端口");
        assertEquals("10.1.2.3",
            ProxyGroovyScriptEngine.parseUpstream(Map.of("host", "10.1.2.3:9002")).host());
        assertNull(ProxyGroovyScriptEngine.parseUpstream(Map.of("host", "10.1.2.3")),
            "缺 port 的配置应判无效（返回 null）");
        assertNull(ProxyGroovyScriptEngine.parseUpstream(Map.of()),
            "空配置应判无效");
    }

    @Test
    @DisplayName("target() 保留 query 并补全前导斜杠")
    void targetKeepsQuery() {
        Upstream up = new Upstream("http", "upstream.local", 8080, 3000, 10000);
        assertEquals("http://upstream.local:8080/api/x?a=1", up.target("/api/x?a=1"));
        assertEquals("http://upstream.local:8080/api/x", up.target("/api/x"));
        assertEquals("http://upstream.local:8080/api/x", up.target("api/x"));
        assertEquals("http://upstream.local:8080/", up.target(""));
    }

    @Test
    @DisplayName("record 配置：交易级显式覆盖 / 未配继承全局默认")
    void recordConfigInheritance() throws IOException {
        Path root = root();
        TxFixtures.writeTx(root, "g", "on", """
            method: GET
            path: /api/on
            record:
              enabled: true
            main: main.groovy
            entry: execute
            """);
        TxFixtures.writeTx(root, "g", "off", """
            method: GET
            path: /api/off
            record:
              enabled: false
            main: main.groovy
            entry: execute
            """);
        ZipFixtures.zipGroup(root, "g", "on", "off");

        ProxyGroovyScriptEngine engine = new ProxyGroovyScriptEngine(root.toString());
        engine.setDefaultRecordEnabled(false);   // 全局关，但"显式开"的交易仍应开
        engine.setHotReloadEnabled(false);
        engine.scanAll();

        assertTrue(((ProxyTransaction) engine.matchRequest("GET", "/api/on").transaction()).recordEnabled,
            "交易级显式 enabled:true 应覆盖全局 false");
        assertFalse(((ProxyTransaction) engine.matchRequest("GET", "/api/off").transaction()).recordEnabled,
            "交易级显式 enabled:false 应保持关");
    }
}