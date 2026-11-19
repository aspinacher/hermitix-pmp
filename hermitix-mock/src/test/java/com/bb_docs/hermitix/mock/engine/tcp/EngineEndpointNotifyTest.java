package com.bb_docs.hermitix.mock.server.engine.tcp;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.ZipFixtures;

/**
 * 端点变更通知：仅在端点集**实际变化**时通知监听器（否则每轮热扫描都重算端口、刷日志）。
 */
class EngineEndpointNotifyTest {

    @TempDir
    Path tempRoot;

    private void writeTcpTx(Path root, String group, String txName, int port) throws IOException {
        Path txDir = root.resolve(group).resolve(txName);
        Files.createDirectories(txDir);
        Files.writeString(txDir.resolve("transaction.yaml"), """
            port: %d
            main: main.groovy
            entry: execute
            """.formatted(port));
        Files.writeString(txDir.resolve("main.groovy"), "void execute(a, b) {}\n");
    }

    @Test
    @DisplayName("端点集无变化时不重复通知；有变化才通知")
    void notifyOnlyOnChange() throws IOException {
        Path root = tempRoot.resolve("scripts").resolve("tcpServer");
        Files.createDirectories(root);
        writeTcpTx(root, "g", "t1", 19001);
        ZipFixtures.zipGroupAll(root, "g");

        TcpGroovyScriptEngine engine = new TcpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        List<Integer> calls = new ArrayList<>();
        engine.setEndpointListener(endpoints -> calls.add(endpoints.size()));
        try {
            engine.scanAll();
            assertEquals(1, calls.size(), "首次扫描应通知一次");

            engine.scanAll();
            engine.scanAll();
            assertEquals(1, calls.size(), "端点集无变化不应重复通知（否则每轮刷日志/重算）");

            // 新增一组 ⇒ 端点集变化 ⇒ 应再通知
            writeTcpTx(root, "h", "t2", 19002);
            ZipFixtures.zipGroupAll(root, "h");
            engine.scanAll();
            assertEquals(2, calls.size(), "端点集变化应通知");
            assertEquals(2, calls.get(1), "第二次应含两个端点");
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("端点通知抛异常：不落签名，下轮重试（不永久丢弃）")
    void listenerExceptionRetried() throws IOException {
        Path root = tempRoot.resolve("scripts").resolve("tcpServer");
        Files.createDirectories(root);
        writeTcpTx(root, "g", "t1", 19001);
        ZipFixtures.zipGroupAll(root, "g");

        TcpGroovyScriptEngine engine = new TcpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        engine.setEndpointListener(eps -> {
            if (calls.incrementAndGet() == 1) {
                throw new RuntimeException("boom");
            }
        });
        try {
            engine.scanAll();   // 第一次抛 → 被 catch → 不落签名
            engine.scanAll();   // 应重试 → 再次调用
            assertTrue(calls.get() >= 2, "通知失败后应下轮重试（此前签名已落、永不再发）");
        } finally {
            engine.close();
        }
    }
}