package com.bb_docs.hermitix.mock.server.http.engine;

import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.ZipFixtures;

/**
 * 引擎的**交易生命周期**（组 zip 内的交易增/删/残缺）：走 `scanUnpackedGroup`→`checkAndReload`→`registerRoute`。
 * 覆盖「整组变更」之外的细粒度行为——重载后组内交易集合应精确等于 zip 内容。
 */
class EngineTransactionLifecycleTest {

    @TempDir
    Path tempRoot;

    private Path root;
    private HttpGroovyScriptEngine engine;

    @BeforeEach
    void setUp() throws IOException {
        root = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(root);
        engine = new HttpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
    }

    @AfterEach
    void tearDown() {
        if (engine != null) {
            engine.close();
        }
    }

    @Test
    @DisplayName("组内新增交易：重载后新路由可用、旧路由仍在")
    void addedTxVisibleAfterReload() throws IOException {
        ZipFixtures.zip(root.resolve("g.zip"), entries("a", "/api/a", "A"));
        engine.scanAll();
        assertNotNull(engine.matchTransaction("/api/a", "GET"));

        Map<String, String> all = new LinkedHashMap<>(entries("a", "/api/a", "A"));
        all.putAll(entries("b", "/api/b", "B"));
        ZipFixtures.zip(root.resolve("g.zip"), all);
        engine.scanAll();

        assertNotNull(engine.matchTransaction("/api/a", "GET"), "旧交易仍在");
        assertNotNull(engine.matchTransaction("/api/b", "GET"), "新增交易应可见");
    }

    @Test
    @DisplayName("组内删除交易：删除的路由消失、其余仍在")
    void removedTxGoneAfterReload() throws IOException {
        Map<String, String> both = new LinkedHashMap<>(entries("a", "/api/a", "A"));
        both.putAll(entries("b", "/api/b", "B"));
        ZipFixtures.zip(root.resolve("g.zip"), both);
        engine.scanAll();
        assertNotNull(engine.matchTransaction("/api/b", "GET"));

        ZipFixtures.zip(root.resolve("g.zip"), entries("a", "/api/a", "A"));   // 去掉 b
        engine.scanAll();

        assertNotNull(engine.matchTransaction("/api/a", "GET"));
        assertNull(engine.matchTransaction("/api/b", "GET"), "删除的交易路由应消失");
    }

    @Test
    @DisplayName("交易缺 main 脚本 ⇒ 不注册")
    void missingMainNotRegistered() throws IOException {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("a/transaction.yaml", tx("/api/a"));   // 声明了 main.groovy 但不含该文件
        ZipFixtures.zip(root.resolve("g.zip"), m);
        engine.scanAll();
        assertNull(engine.matchTransaction("/api/a", "GET"));
    }

    @Test
    @DisplayName("交易目录缺 transaction.yaml ⇒ 不注册")
    void missingConfigNotRegistered() throws IOException {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("a/main.groovy", script("A"));   // 只有脚本、无 transaction.yaml
        ZipFixtures.zip(root.resolve("g.zip"), m);
        engine.scanAll();
        assertEquals(0, engine.getAllTransactions().size(), "缺配置不应注册为交易");
    }

    @Test
    @DisplayName("多组并存：跨组路由互不干扰")
    void multipleGroups() throws IOException {
        ZipFixtures.zip(root.resolve("g1.zip"), entries("a", "/api/a", "A"));
        ZipFixtures.zip(root.resolve("g2.zip"), entries("b", "/api/b", "B"));
        engine.scanAll();

        assertEquals(2, engine.allGroups().size());
        assertEquals("g1", engine.matchTransaction("/api/a", "GET").transaction().getGroup());
        assertEquals("g2", engine.matchTransaction("/api/b", "GET").transaction().getGroup());
    }

    // ===== 辅助 =====

    private static Map<String, String> entries(String txName, String path, String marker) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(txName + "/transaction.yaml", tx(path));
        m.put(txName + "/main.groovy", script(marker));
        return m;
    }

    private static String tx(String path) {
        return "method: GET\npath: " + path + "\nmain: main.groovy\nentry: execute";
    }

    private static String script(String marker) {
        return "void execute(request, response) { response.json([v: '" + marker + "']) }";
    }

}