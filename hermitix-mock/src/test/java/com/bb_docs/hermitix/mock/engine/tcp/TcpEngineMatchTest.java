package com.bb_docs.hermitix.mock.server.engine.tcp;

import com.bb_docs.hermitix.mock.server.base.Transaction;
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
 * TcpGroovyScriptEngine 的查找方法：按 cmdId / routeKey（或交易名）/ port 定位交易。
 */
class TcpEngineMatchTest {

    @TempDir
    Path tempRoot;

    @Test
    @DisplayName("按 cmdId / routeKey / 交易名 / port 查找交易")
    void matchByVariousKeys() throws IOException {
        Path root = tempRoot.resolve("scripts").resolve("tcpServer");
        Files.createDirectories(root);
        TxFixtures.writeTx(root, "g", "t1", "port: 9000\ncmdId: 100\nrouteKey: rk1\nmain: main.groovy\nentry: execute\n");
        TxFixtures.writeTx(root, "g", "t2", "port: 9000\ncmdId: 200\nmain: main.groovy\nentry: execute\n");
        ZipFixtures.zipGroupAll(root, "g");

        TcpGroovyScriptEngine engine = new TcpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        try {
            Transaction byCmd = engine.matchByCmdId(100);
            assertNotNull(byCmd);
            assertEquals("t1", byCmd.getName());
            assertNull(engine.matchByCmdId(999), "未注册的 cmdId 应为 null");

            assertEquals("t1", engine.matchByRouteKey("rk1").getName(), "按 routeKey 命中");
            assertEquals("t2", engine.matchByRouteKey("t2").getName(), "按交易名命中");
            assertNull(engine.matchByRouteKey("nope"));

            assertNotNull(engine.matchByPort(9000), "按端口应命中");
            assertNull(engine.matchByPort(9999));

            assertEquals(2, engine.getAllTcpTransactions().size());
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("跨组查询：allGroups / getAllTransactions / findTransactionByCmdId")
    void crossGroupQueries() throws IOException {
        Path root = tempRoot.resolve("scripts").resolve("tcpServer");
        Files.createDirectories(root);
        TxFixtures.writeTx(root, "g1", "t1", "port: 9001\ncmdId: 100\nmain: main.groovy\nentry: execute\n");
        TxFixtures.writeTx(root, "g2", "t2", "port: 9002\ncmdId: 200\nmain: main.groovy\nentry: execute\n");
        ZipFixtures.zipGroupAll(root, "g1");
        ZipFixtures.zipGroupAll(root, "g2");

        TcpGroovyScriptEngine engine = new TcpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        try {
            assertEquals(2, engine.allGroups().size(), "应有两组");
            assertEquals(2, engine.getAllTransactions().size());
            assertEquals("t1", engine.findTransactionByCmdId(100).getName());
            assertNull(engine.findTransactionByCmdId(300));
        } finally {
            engine.close();
        }
    }
}