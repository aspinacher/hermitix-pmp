package com.bb_docs.hermitix.mock.server.http.engine;

import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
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
 * 关闭热加载（scanInterval=0）时**初次扫描仍须执行**：否则路由不注册、TCP 端口永不绑定。
 */
class HotReloadDisabledInitialScanTest {

    @TempDir
    Path tempRoot;

    @Test
    @DisplayName("热加载关闭：startHotReload 仍执行初次扫描，路由可用")
    void disabledHotReloadStillScansInitially() throws IOException {
        Path root = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(root);
        TxFixtures.tx(root, "g", "ping").method("GET").path("/api/ping").write();
        ZipFixtures.zipGroupAll(root, "g");

        HttpGroovyScriptEngine engine = new HttpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.setScanIntervalSeconds(0);
        engine.startHotReload();   // 关闭周期扫描，但初次扫描必须发生
        try {
            assertNotNull(engine.matchTransaction("/api/ping", "GET"),
                "关闭热加载后初次扫描仍应注册路由");
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("startHotReload 幂等：重复调用不重复排期、不抛（TCP 多端口共享引擎时关键）")
    void startHotReloadIdempotent() throws IOException {
        Path root = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(root);
        TxFixtures.tx(root, "g", "ping").method("GET").path("/api/ping").write();
        ZipFixtures.zipGroupAll(root, "g");

        HttpGroovyScriptEngine engine = new HttpGroovyScriptEngine(root.toString());
        engine.setScanIntervalSeconds(3600);   // 别真的周期扫
        try {
            engine.startHotReload();
            assertDoesNotThrow(engine::startHotReload, "重复 startHotReload 应幂等（第二次直接返回）");
            assertNotNull(engine.matchTransaction("/api/ping", "GET"), "路由仍可用");
        } finally {
            engine.close();
        }
    }
}