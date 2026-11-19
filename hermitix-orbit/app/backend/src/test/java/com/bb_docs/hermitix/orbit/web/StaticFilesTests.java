package com.bb_docs.hermitix.orbit.web;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 前端产物托管 {@link StaticFiles}：真临时外部目录 + classpath 兜底机制（S-232 P1 起仓库**不再内置**
 * `static/` 产物——兜底用例自行向 `target/classes/static/` 播种再清理，测的是机制不是库存）。
 *
 * <p>钉三件事：**越界拿不到东西**（`..` 一律拒，带扩展名的未命中不回退成 HTML）；
 * **SPA 回退只在「不像静态文件」的路径上发生**（`/cases` 回 index，`/assets/x.js` 拼错就 404，
 * 否则前端 `JSON.parse` 会吃到一坨 HTML）；**缓存分两层**（内容哈希的 `assets/**` 长缓存 immutable，
 * 入口文件 no-cache，不然发版后浏览器还吃旧 index）。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class StaticFilesTests {

    @Test
    void servesExistingExternalFile(@TempDir Path root) throws Exception {
        Path dir = Files.createDirectories(root.resolve("www/assets"));
        Files.writeString(dir.resolve("app-9f3a.js"), "console.log(1)", StandardCharsets.UTF_8);

        StaticFiles files = new StaticFiles(root.resolve("www").toString());
        StaticFiles.Served served = files.resolve("/assets/app-9f3a.js");

        assertNotNull(served);
        assertEquals("assets/app-9f3a.js", served.path);
        assertArrayEquals("console.log(1)".getBytes(StandardCharsets.UTF_8), served.content);
    }

    @Test
    void rootAndDirectoryPathsResolveToIndex(@TempDir Path root) throws Exception {
        Path dir = Files.createDirectories(root.resolve("www"));
        Files.writeString(dir.resolve("index.html"), "SHELL", StandardCharsets.UTF_8);

        StaticFiles files = new StaticFiles(dir.toString());

        assertEquals("index.html", files.resolve("/").path, "根路径 → 首页");
        assertEquals("index.html", files.resolve("/cases/").path, "目录路径 → 首页");
        assertEquals("index.html", files.resolve("/cases").path, "无扩展名的未命中 → SPA 回退");
    }

    @Test
    void missingAssetWithExtensionDoesNotFallBackToHtml(@TempDir Path root) throws Exception {
        Path dir = Files.createDirectories(root.resolve("www"));
        Files.writeString(dir.resolve("index.html"), "SHELL", StandardCharsets.UTF_8);

        StaticFiles files = new StaticFiles(dir.toString());

        assertNull(files.resolve("/assets/app-deadbeef.js"), "拼错的资源要 404，不能回退成 HTML");
        assertNull(files.resolve("/favicon.ico"), "带扩展名同理");
    }

    @Test
    void pathTraversalCannotEscapeExternalDir(@TempDir Path root) throws Exception {
        Path dir = Files.createDirectories(root.resolve("www"));
        Files.writeString(dir.resolve("index.html"), "SHELL", StandardCharsets.UTF_8);
        Files.writeString(root.resolve("secret.txt"), "TOP SECRET", StandardCharsets.UTF_8);

        StaticFiles files = new StaticFiles(dir.toString());

        assertNull(files.resolve("/../secret.txt"), "带扩展名的越界路径直接拒");
        assertNull(files.resolve("/.."), "越界路径不给回退");
        StaticFiles.Served fallback = files.resolve("/../secret");
        assertTrue(fallback == null || !new String(fallback.content, StandardCharsets.UTF_8).contains("TOP SECRET"),
                "不带扩展名时也只能回退到首页，绝不吐出目录外的文件");
    }

    @Test
    void externalDirTakesPrecedenceOverBundledAssets(@TempDir Path root) throws Exception {
        Path dir = Files.createDirectories(root.resolve("www"));
        Files.writeString(dir.resolve("index.html"), "OPERATOR-EDITED", StandardCharsets.UTF_8);

        StaticFiles files = new StaticFiles(dir.toString());
        StaticFiles.Served served = files.resolve("/");

        assertNotNull(served);
        assertEquals("OPERATOR-EDITED", new String(served.content, StandardCharsets.UTF_8),
                "外部目录优先于 jar 内置（运维要能热修页面）");
    }

    @Test
    void blankExternalDirFallsBackToSeededClasspathStatic() throws Exception {
        seedBundledIndex();
        try {
            StaticFiles files = new StaticFiles("");

            StaticFiles.Served served = files.resolve("/");
            assertNotNull(served, "classpath 兜底机制：播种后应能命中 static/index.html");
            assertEquals("index.html", served.path);
            assertArrayEquals("BUNDLED-SHELL".getBytes(StandardCharsets.UTF_8), served.content);
        } finally {
            unseedBundledIndex();
        }
    }

    @Test
    void availableFollowsSeededClasspathAndEmptyRepo() throws Exception {
        seedBundledIndex();
        try {
            assertTrue(new StaticFiles(null).available(), "classpath 播种了 index.html → 可托管");
        } finally {
            unseedBundledIndex();
        }
        // S-232 P1：产物出库后，仓库**不再内置** static/ —— 未挂 WEB_DIR 且未播种时无可托管页面，
        // 由 deploy 的前端产物卷（WEB_DIR）提供页面（分离部署契约，见 StaticFiles 类注释）。
        assertFalse(new StaticFiles(null).available(), "未播种且无外部目录 → 不可托管（不再有内置产物）");
    }

    @Test
    void cacheControlSplitsHashedAssetsFromEntryFiles() {
        assertEquals("public, max-age=31536000, immutable", StaticFiles.cacheControl("assets/index-9f3a.js"));
        assertEquals("no-cache", StaticFiles.cacheControl("index.html"));
        assertEquals("no-cache", StaticFiles.cacheControl("favicon.svg"));
    }

    @Test
    void contentTypeMapsCommonExtensions() {
        assertEquals("text/html; charset=utf-8", StaticFiles.contentType("index.html"));
        assertEquals("text/javascript; charset=utf-8", StaticFiles.contentType("a/b.js"));
        assertEquals("text/javascript; charset=utf-8", StaticFiles.contentType("a/b.mjs"));
        assertEquals("text/css; charset=utf-8", StaticFiles.contentType("a.css"));
        assertEquals("application/json; charset=utf-8", StaticFiles.contentType("a.json"));
        assertEquals("application/json; charset=utf-8", StaticFiles.contentType("a.js.map"));
        assertEquals("image/svg+xml", StaticFiles.contentType("logo.svg"));
        assertEquals("image/png", StaticFiles.contentType("a.png"));
        assertEquals("image/jpeg", StaticFiles.contentType("a.jpg"));
        assertEquals("image/jpeg", StaticFiles.contentType("a.JPEG"), "扩展名大小写不敏感");
        assertEquals("image/gif", StaticFiles.contentType("a.gif"));
        assertEquals("image/x-icon", StaticFiles.contentType("favicon.ico"));
        assertEquals("font/woff", StaticFiles.contentType("a.woff"));
        assertEquals("font/woff2", StaticFiles.contentType("a.woff2"));
        assertEquals("application/octet-stream", StaticFiles.contentType("a.bin"), "未知类型回落二进制流");
        assertEquals("application/octet-stream", StaticFiles.contentType("no-extension"));
    }

    @Test
    void looksLikeAssetChecksExtensionAfterLastSlash() {
        assertTrue(StaticFiles.looksLikeAsset("/assets/app-9f3a.js"));
        assertTrue(StaticFiles.looksLikeAsset("/favicon.ico"));
        assertFalse(StaticFiles.looksLikeAsset("/v1.2/cases"), "点号在目录段里不算扩展名");
    }

    // ── S-232 P1：classpath 兜底用例的播种/清理（工作目录已钉回仓库根，target/classes 路径确定） ──

    private static void seedBundledIndex() throws Exception {
        Files.createDirectories(Path.of("target/classes/static"));
        Files.writeString(Path.of("target/classes/static/index.html"), "BUNDLED-SHELL", StandardCharsets.UTF_8);
    }

    private static void unseedBundledIndex() throws Exception {
        Files.deleteIfExists(Path.of("target/classes/static/index.html"));
    }
}
