package com.bb_docs.hermitix.orbit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 前端静态资源与 **SPA 回退**：起一个指定了前端目录（临时）的实例——`/` 与带扩展名的资源走静态，
 * 其它非接口路径回退 `index.html`；**带扩展名却没命中的资源不回退**（404，避免拼错资源也白屏）。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
class ApiIntegrationStaticTests extends ApiIntegrationBase {

    private static Path webDir;

    @BeforeAll
    static void startServer() throws Exception {
        webDir = TestTemp.dir("hermitix-orbit-web");
        Files.writeString(webDir.resolve("index.html"), "<!doctype html><title>Hermitix SPA</title>");
        Path assets = Files.createDirectories(webDir.resolve("assets"));
        Files.writeString(assets.resolve("app-abc123.css"), "body{}");
        boot(Path.of("app/modules").toAbsolutePath(), webDir.toString());
    }

    @AfterAll
    static void stopServer() throws Exception {
        shutdown();
    }

    @Test
    void servesSpaAssetsAndFallback() throws Exception {
        // 首页
        HttpResponse<String> root = sendAnon("GET", "/");
        assertEquals(200, root.statusCode());
        assertTrue(root.body().contains("Hermitix SPA"));
        // 带内容哈希的静态资源
        assertEquals(200, sendAnon("GET", "/assets/app-abc123.css").statusCode());
        // 前端路由 → 回退 index.html
        HttpResponse<String> spa = sendAnon("GET", "/cases/123");
        assertEquals(200, spa.statusCode());
        assertTrue(spa.body().contains("Hermitix SPA"));
        // 带扩展名却未命中 → 不回退，404
        assertEquals(404, sendAnon("GET", "/assets/missing.js").statusCode());
    }
}
