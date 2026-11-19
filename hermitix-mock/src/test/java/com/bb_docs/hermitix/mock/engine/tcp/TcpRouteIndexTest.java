package com.bb_docs.hermitix.mock.server.engine.tcp;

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
 * TCP 路由索引：cmdId / routeKey / 交易名 / 端口 / 组 查表，且**热加载后重建**。
 */
class TcpRouteIndexTest {

    @TempDir
    Path tempRoot;

    private Path root() throws IOException {
        Path r = tempRoot.resolve("scripts").resolve("tcpServer");
        Files.createDirectories(r);
        return r;
    }

    private TcpGroovyScriptEngine engine(Path root) {
        TcpGroovyScriptEngine e = new TcpGroovyScriptEngine(root.toString());
        e.setHotReloadEnabled(false);
        return e;
    }

    @Test
    @DisplayName("按组取名序最小交易（端口路由用），跨组隔离")
    void transactionsOfGroupSorted() throws IOException {
        Path root = root();
        TxFixtures.writeTx(root, "g1", "zz", "port: 9000\nmain: main.groovy\nentry: execute\n");
        TxFixtures.writeTx(root, "g1", "aa", "port: 9000\nmain: main.groovy\nentry: execute\n");
        TxFixtures.writeTx(root, "g2", "mm", "port: 9001\nmain: main.groovy\nentry: execute\n");
        ZipFixtures.zipGroup(root, "g1", "zz", "aa");
        ZipFixtures.zipGroup(root, "g2", "mm");

        TcpGroovyScriptEngine e = engine(root);
        try {
            e.scanAll();
            var g1 = e.tcpTransactionsOfGroup("g1");
            assertEquals(2, g1.size());
            assertEquals("aa", g1.get(0).getName(), "组内应按交易名序排序");
            assertEquals(1, e.tcpTransactionsOfGroup("g2").size());
            assertTrue(e.tcpTransactionsOfGroup("nope").isEmpty(), "未知组返回空表");
        } finally {
            e.close();
        }
    }

    @Test
    @DisplayName("同名跨组：routeKey/交易名/端口 取组名序最小者（确定）")
    void crossGroupDeterministic() throws IOException {
        Path root = root();
        TxFixtures.writeTx(root, "gB", "t", "port: 9000\nrouteKey: rk\nmain: main.groovy\nentry: execute\n");
        TxFixtures.writeTx(root, "gA", "t", "port: 9000\nrouteKey: rk\nmain: main.groovy\nentry: execute\n");
        ZipFixtures.zipGroup(root, "gB", "t");
        ZipFixtures.zipGroup(root, "gA", "t");

        TcpGroovyScriptEngine e = engine(root);
        try {
            e.scanAll();
            assertEquals("gA", e.matchByRouteKey("rk").getGroup(), "同名取组名序最小者 gA");
            assertEquals("gA", e.matchByRouteKey("t").getGroup(), "按交易名回退亦确定");
            assertEquals("gA", e.matchByPort(9000).getGroup(), "端口命中亦确定");
        } finally {
            e.close();
        }
    }

    @Test
    @DisplayName("热加载改 cmdId：索引重建，旧 cmdId 失效、新 cmdId 生效")
    void indexRebuildsOnReload() throws IOException, InterruptedException {
        Path root = root();
        TxFixtures.writeTx(root, "g", "t", "port: 9000\ncmdId: 100\nmain: main.groovy\nentry: execute\n");
        ZipFixtures.zipGroup(root, "g", "t");

        TcpGroovyScriptEngine e = engine(root);
        try {
            e.scanAll();
            assertNotNull(e.matchByCmdId(100));

            Thread.sleep(1100);
            TxFixtures.writeTx(root, "g", "t", "port: 9000\ncmdId: 200\nmain: main.groovy\nentry: execute\n");
            ZipFixtures.zipGroup(root, "g", "t");
            e.scanAll();
            assertNull(e.matchByCmdId(100), "旧 cmdId 应失效");
            assertNotNull(e.matchByCmdId(200), "新 cmdId 应生效");
        } finally {
            e.close();
        }
    }
}