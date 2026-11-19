package com.bb_docs.hermitix.mock.server.engine.proxy;

import com.bb_docs.hermitix.mock.server.engine.proxy.ProxyGroovyScriptEngine.Upstream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.ZipFixtures;
import com.bb_docs.hermitix.mock.server.testing.TxFixtures;

/**
 * 代理引擎的**注册日志口径**：注册成功那一条必须让人看出「配了拦截 / 没配拦截」，
 * 以及最终转发目标。之所以单独立类（不与 {@code ProxyGroovyScriptEngineTest} 同包：
 * 那个在 {@code server.proxy}，访问不到 protected 的 describe*）：本是引擎内部口径的断言。
 */
class ProxyRegistrationLogTest {

    @TempDir
    Path tempRoot;

    private Path root() throws IOException {
        Path r = tempRoot.resolve("scripts").resolve("proxyServer");
        Files.createDirectories(r);
        return r;
    }

    @Test
    @DisplayName("注册日志描述：带拦截入口与目标；未配拦截也明说（不许静默）")
    void describeRegistrationShowsIntercept() throws IOException {
        Path root = root();
        TxFixtures.writeTx(root, "g", "withicept", """
            method: GET
            path: /api/icept
            intercept: intercept
            upstream:
              host: 10.0.0.1
              port: 9001
            main: main.groovy
            entry: execute
            """);
        TxFixtures.writeTx(root, "g", "noicept", """
            method: GET
            path: /api/plain
            main: main.groovy
            entry: execute
            """);
        ZipFixtures.zipGroup(root, "g", "withicept", "noicept");

        ProxyGroovyScriptEngine engine = new ProxyGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();

        ProxyTransaction with = (ProxyTransaction) engine.matchRequest("GET", "/api/icept").transaction();
        ProxyTransaction without = (ProxyTransaction) engine.matchRequest("GET", "/api/plain").transaction();

        String d1 = engine.describeRegistration(with);
        assertTrue(d1.contains("GET /api/icept"), "注册描述应含路由: " + d1);
        assertTrue(d1.contains("10.0.0.1:9001"), "注册描述应含目标: " + d1);
        assertTrue(d1.contains("拦截入口: intercept"),
            "配了 intercept 就必须在注册日志里可见——否则用户无法从日志判断拦截是否生效，只能抓包试: " + d1);

        String d2 = engine.describeRegistration(without);
        assertTrue(d2.contains("[无拦截]"), "没配拦截也要明说，别让『没生效』和『没配』看着一样: " + d2);

        // 冲突告警用 describeRoute，**不**该被拦截信息撑长（两个交易并排打印）
        String shortRoute = engine.describeRoute(with);
        assertFalse(shortRoute.contains("拦截入口"), "describeRoute 用于冲突告警，应保持简洁: " + shortRoute);
    }

    @Test
    @DisplayName("拦截入口名为空白视为未配（与 ProxyTransaction 归一化一致）")
    void blankInterceptTreatedAsAbsent() {
        // 与 ProxyTransaction 构造里的 blank→null 归一化对齐：别让 describe* 与 hasIntercept 打架
        ProxyTransaction tx = new ProxyTransaction(null, "t", null, "main.groovy", "execute",
            "GET", "/api/x", new Upstream("http", "h", 80, 3000, 10000), true, null, "   ");
        assertFalse(tx.hasIntercept(), "空白 intercept 应视为未配");
        assertNull(tx.interceptMethod);
    }
}