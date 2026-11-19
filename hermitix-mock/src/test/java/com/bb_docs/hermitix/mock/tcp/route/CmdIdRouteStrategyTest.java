package com.bb_docs.hermitix.mock.server.tcp.route;

import com.bb_docs.hermitix.mock.server.engine.tcp.TcpGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.tcp.context.TcpRequestContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CmdId 路由策略：从 cmdId/msgType 头（或 pathParams）取消息类型、按 cmdId 命中交易；
 * 非数字 / 无头 / 未注册 cmdId 一律返回 null。
 */
class CmdIdRouteStrategyTest {

    @TempDir
    Path tempRoot;

    private TcpGroovyScriptEngine engineWithTx() throws IOException {
        Path root = tempRoot.resolve("scripts").resolve("tcpServer");
        Files.createDirectories(root);
        Path txDir = root.resolve("g").resolve("t1");
        Files.createDirectories(txDir);
        Files.writeString(txDir.resolve("transaction.yaml"),
            "port: 19000\ncmdId: 100\nmain: main.groovy\nentry: execute\n");
        Files.writeString(txDir.resolve("main.groovy"), "void execute(a, b) {}\n");
        try (var zf = new java.util.zip.ZipOutputStream(Files.newOutputStream(root.resolve("g.zip")))) {
            try (var walk = Files.walk(root.resolve("g"))) {
                for (Path f : walk.filter(Files::isRegularFile).toList()) {
                    zf.putNextEntry(new java.util.zip.ZipEntry(
                        root.resolve("g").relativize(f).toString().replace('\\', '/')));
                    zf.write(Files.readAllBytes(f));
                    zf.closeEntry();
                }
            }
        }
        TcpGroovyScriptEngine engine = new TcpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        return engine;
    }

    private static TcpRequestContext req(Map<String, List<String>> headers, Map<String, String> pathParams) {
        return new TcpRequestContext(new byte[0], headers, Map.of(), pathParams, "127.0.0.1");
    }

    @Test
    @DisplayName("cmdId 头命中；msgType/pathParams 回退；非数字/无头/未命中返回 null")
    void matchVariants() throws IOException {
        TcpGroovyScriptEngine engine = engineWithTx();
        CmdIdRouteStrategy s = new CmdIdRouteStrategy();
        try {
            assertEquals("t1", s.match(req(Map.of("cmdId", List.of("100")), Map.of()), engine)
                .transaction().getName(), "按 cmdId 头命中");

            assertNotNull(s.match(req(Map.of("msgType", List.of("100")), Map.of()), engine),
                "无 cmdId 头时应回退 msgType 头");

            assertNotNull(s.match(req(Map.of(), Map.of("cmdId", "100")), engine),
                "无头时应回退 pathParams");

            assertNull(s.match(req(Map.of("cmdId", List.of("abc")), Map.of()), engine),
                "非数字 cmdId 应返回 null");
            assertNull(s.match(req(Map.of(), Map.of()), engine), "无任何标识应返回 null");
            assertNull(s.match(req(Map.of("cmdId", List.of("999")), Map.of()), engine),
                "未注册 cmdId 应返回 null");
        } finally {
            engine.close();
        }
    }
}
