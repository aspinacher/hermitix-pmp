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
 * HTTP 路由优先级：重叠路由（字面 vs 模板）的命中选择必须是**确定的**——
 * 原实现按 ConcurrentHashMap 迭代序取首个匹配，命中不确定、重启即变。
 */
class HttpRoutingPrecedenceTest {

    @TempDir
    Path tempRoot;

    @Test
    @DisplayName("字面路径优先于模板：/api/items 命中字面，/api/999 落模板")
    void literalBeatsTemplate() throws IOException {
        Path root = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(root);
        TxFixtures.writeTx(root, "g", "items", TxFixtures.getYaml("GET", "/api/items"));     // 字面
        TxFixtures.writeTx(root, "g", "byId", TxFixtures.getYaml("GET", "/api/{id}"));       // 模板
        ZipFixtures.zipGroupAll(root, "g");

        HttpGroovyScriptEngine engine = new HttpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        try {
            assertEquals("items",
                engine.matchTransaction("/api/items", "GET").transaction().getName(),
                "字面路径应优先于模板，命中确定");
            assertEquals("byId",
                engine.matchTransaction("/api/999", "GET").transaction().getName(),
                "模板兜底");
            // 重复多次结果稳定
            for (int i = 0; i < 5; i++) {
                assertEquals("items",
                    engine.matchTransaction("/api/items", "GET").transaction().getName());
            }
        } finally {
            engine.close();
        }
    }

    @Test
    @DisplayName("同路径不同名的重复路由：命中恒为交易名序最小者（确定）")
    void samePathDifferentNamesDeterministic() throws IOException {
        Path root = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(root);
        TxFixtures.writeTx(root, "g", "zz", TxFixtures.getYaml("GET", "/api/dup"));
        TxFixtures.writeTx(root, "g", "aa", TxFixtures.getYaml("GET", "/api/dup"));
        ZipFixtures.zipGroupAll(root, "g");

        HttpGroovyScriptEngine engine = new HttpGroovyScriptEngine(root.toString());
        engine.setHotReloadEnabled(false);
        engine.scanAll();
        try {
            for (int i = 0; i < 5; i++) {
                assertEquals("aa",
                    engine.matchTransaction("/api/dup", "GET").transaction().getName(),
                    "重复路由应确定性命中交易名序最小者");
            }
        } finally {
            engine.close();
        }
    }
}