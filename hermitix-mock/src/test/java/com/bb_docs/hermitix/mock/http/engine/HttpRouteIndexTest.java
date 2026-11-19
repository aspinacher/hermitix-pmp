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
 * HTTP 路由索引（字面精确表 + 模板/正则有序列）的正确性与热加载重建。
 */
class HttpRouteIndexTest {

    @TempDir
    Path tempRoot;

    private Path root() throws IOException {
        Path r = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(r);
        return r;
    }


    private HttpGroovyScriptEngine engine(Path root) {
        HttpGroovyScriptEngine e = new HttpGroovyScriptEngine(root.toString());
        e.setHotReloadEnabled(false);
        return e;
    }

    @Test
    @DisplayName("索引按 method 分表：同名路径 GET/POST 各命中各自交易")
    void methodSeparation() throws IOException {
        Path root = root();
        TxFixtures.tx(root, "g", "gx").method("GET").path("/api/x").write();
        TxFixtures.tx(root, "g", "px").method("POST").path("/api/x").write();
        ZipFixtures.zipGroup(root, "g", "gx", "px");

        HttpGroovyScriptEngine e = engine(root);
        try {
            e.scanAll();
            assertEquals("gx", e.matchTransaction("/api/x", "GET").transaction().getName());
            assertEquals("px", e.matchTransaction("/api/x", "POST").transaction().getName());
            assertNull(e.matchTransaction("/api/x", "PUT"), "未注册的方法不命中");
        } finally {
            e.close();
        }
    }

    @Test
    @DisplayName("模板路由经索引仍提取 pathParams")
    void templateParamsViaIndex() throws IOException {
        Path root = root();
        TxFixtures.tx(root, "g", "byId").method("GET").path("/api/users/{id}").write();
        ZipFixtures.zipGroup(root, "g", "byId");

        HttpGroovyScriptEngine e = engine(root);
        try {
            e.scanAll();
            var m = e.matchTransaction("/api/users/42", "GET");
            assertNotNull(m);
            assertEquals("byId", m.transaction().getName());
            assertEquals("42", m.pathParams().get("id"), "路径参数应经索引保留");
        } finally {
            e.close();
        }
    }

    @Test
    @DisplayName("正则路由经索引仍命中")
    void regexViaIndex() throws IOException {
        Path root = root();
        TxFixtures.tx(root, "g", "digits").method("GET").path("/api/items/\\d+").write();
        ZipFixtures.zipGroup(root, "g", "digits");

        HttpGroovyScriptEngine e = engine(root);
        try {
            e.scanAll();
            assertEquals("digits", e.matchTransaction("/api/items/123", "GET").transaction().getName());
            assertNull(e.matchTransaction("/api/items/abc", "GET"));
        } finally {
            e.close();
        }
    }

    @Test
    @DisplayName("字面优先、模板兜底")
    void literalThenTemplate() throws IOException {
        Path root = root();
        TxFixtures.tx(root, "g", "items").method("GET").path("/api/items").write();
        TxFixtures.tx(root, "g", "byId").method("GET").path("/api/{id}").write();
        ZipFixtures.zipGroup(root, "g", "items", "byId");

        HttpGroovyScriptEngine e = engine(root);
        try {
            e.scanAll();
            assertEquals("items", e.matchTransaction("/api/items", "GET").transaction().getName());
            assertEquals("byId", e.matchTransaction("/api/other", "GET").transaction().getName());
        } finally {
            e.close();
        }
    }

    @Test
    @DisplayName("热加载删除字面路由：索引重建后回落到模板")
    void indexRebuildsOnRemoval() throws IOException, InterruptedException {
        Path root = root();
        TxFixtures.tx(root, "g", "items").method("GET").path("/api/items").write();
        TxFixtures.tx(root, "g", "byId").method("GET").path("/api/{id}").write();
        ZipFixtures.zipGroup(root, "g", "items", "byId");

        HttpGroovyScriptEngine e = engine(root);
        try {
            e.scanAll();
            assertEquals("items", e.matchTransaction("/api/items", "GET").transaction().getName());

            Thread.sleep(1100);
            ZipFixtures.zipGroup(root, "g", "byId");     // 只保留模板
            e.scanAll();
            assertEquals("byId", e.matchTransaction("/api/items", "GET").transaction().getName(),
                "字面路由删除后，索引应重建并回落到模板");
        } finally {
            e.close();
        }
    }
}