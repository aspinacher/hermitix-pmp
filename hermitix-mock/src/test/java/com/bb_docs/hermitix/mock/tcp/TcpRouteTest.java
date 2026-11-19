package com.bb_docs.hermitix.mock.server.tcp;

import com.bb_docs.hermitix.mock.server.engine.tcp.TcpGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.MatchResult;
import com.bb_docs.hermitix.mock.server.base.Transaction;
import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import com.bb_docs.hermitix.mock.server.tcp.context.TcpRequestContext;
import com.bb_docs.hermitix.mock.server.tcp.context.TcpResponseContext;
import com.bb_docs.hermitix.mock.server.tcp.route.CmdIdRouteStrategy;
import com.bb_docs.hermitix.mock.server.tcp.route.RouteStrategy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TCP 路由测试：
 * 验证根据 cmdId 路由到正确交易并执行。
 * 使用脚本根目录下的 pack.zip、echo.zip 等。
 */
class TcpRouteTest {

    @TempDir
    Path tempRoot;

    private Path scriptRootDir;
    private TcpGroovyScriptEngine engine;

    @BeforeEach
    void setUp() throws IOException {
        // 创建测试目录结构
        scriptRootDir = tempRoot.resolve("scripts").resolve("tcpServer");
        Files.createDirectories(scriptRootDir);

        // 复制项目中已存在的 zip 包
        Path projectScriptsDir = Path.of("scripts/tcpServer").toAbsolutePath();
        Files.copy(projectScriptsDir.resolve("pack.zip"), scriptRootDir.resolve("pack.zip"));
        Files.copy(projectScriptsDir.resolve("echo.zip"), scriptRootDir.resolve("echo.zip"));
        Files.copy(projectScriptsDir.resolve("_common.zip"), scriptRootDir.resolve("_common.zip"));

        // 初始化引擎
        engine = new TcpGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
    }

    @AfterEach
    void tearDown() {
        if (engine != null) {
            engine.close();
        }
    }

    @Test
    void testCmdIdRouting_executesCorrectTransaction() {
        // 验证能按 cmdId 找到交易
        Transaction packTx = engine.matchByCmdId(100);
        assertNotNull(packTx, "cmdId=100 should map to pack transaction");
        assertEquals("pack", packTx.getName());

        Transaction echoTx = engine.matchByCmdId(200);
        assertNotNull(echoTx, "cmdId=200 should map to echo transaction");
        assertEquals("echo", echoTx.getName());

        // 验证不存在的 cmdId 返回 null
        assertNull(engine.matchByCmdId(9999), "Unknown cmdId should return null");
    }

    @Test
    void testCmdIdRouteStrategy_executesScript() {
        // 创建 cmdId 路由策略
        RouteStrategy strategy = new CmdIdRouteStrategy("cmdId", "msgType");

        // 构造带 cmdId 头的请求
        Map<String, List<String>> headers = new HashMap<>();
        headers.put("cmdId", List.of("100"));
        TcpRequestContext request = new TcpRequestContext(
            "hello".getBytes(), headers, Collections.emptyMap(), Collections.emptyMap(), "127.0.0.1");

        // 路由匹配
        MatchResult match = strategy.match(request, engine);
        assertNotNull(match, "Should route cmdId=100");
        assertEquals("pack", match.transaction().getName());

        // 执行交易
        ResponseContext response = new TcpResponseContext();
        assertDoesNotThrow(() -> match.transaction().execute(request, response),
            "pack transaction should execute successfully");

        assertEquals("ECHO:hello", response.getBody(), "Should echo with ECHO: prefix");
    }
}