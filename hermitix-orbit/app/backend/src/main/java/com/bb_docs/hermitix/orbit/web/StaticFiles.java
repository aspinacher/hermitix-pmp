package com.bb_docs.hermitix.orbit.web;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

/**
 * 前端产物托管：**外部目录优先，其次 jar 内置的 `classpath:/static/`**。
 *
 * <p>外部目录便于运维替换 / 热修页面；jar 内置则保证 `java -jar` 单文件就能出页面
 * （S-232 P1 起前端产物出库到 `target/frontend-dist/`，经 `WEB_DIR` 卷挂载托管；
 * 仓库不再内置产物，jar 内置仅作兜底——单 jar 形态须搭配前端产物目录）。</p>
 *
 * <p><b>SPA 回退</b>：前端用 history 路由，`/cases`、`/defects/12` 在服务器上没有对应文件，
 * 必须回退到 `index.html`，否则刷新即白屏。但**带扩展名却没命中的路径不回退**——否则拼错的资源
 * 会拿到一坨 HTML，前端 `JSON.parse` 崩溃、404 语义也随之丢失。</p>
 *
 * <p><b>缓存分层</b>：内容哈希命名的 `assets/**` 长缓存且 `immutable`，`index.html`、`favicon` 等
 * 固定名文件 `no-cache`——否则发版后浏览器仍会加载旧入口。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class StaticFiles {

    /** 一次解析的结果：**实际提供的相对路径**（回退时是 `index.html`）与内容。 */
    public static class Served {
        public String path;
        public byte[] content;

        public Served(String path, byte[] content) {
            this.path = path;
            this.content = content;
        }
    }

    private final File externalDir;

    public StaticFiles(String externalDir) {
        this.externalDir = externalDir == null || externalDir.isEmpty() ? null : new File(externalDir);
    }

    /** 是否有页面可托管（外部目录存在，或 jar 内置产物在）。 */
    public boolean available() {
        return (externalDir != null && externalDir.isDirectory()) || load("index.html") != null;
    }

    /**
     * 解析请求路径到实际提供的资源（含 SPA 回退）。
     *
     * @param requestPath 请求路径（如 `/`、`/cases`、`/assets/x-hash.js`）
     * @return 命中的资源；未命中返回 null（调用方据此回 404）
     */
    public Served resolve(String requestPath) {
        String relative = normalize(requestPath);
        if (relative != null) {
            byte[] direct = load(relative);
            if (direct != null) {
                return new Served(relative, direct);
            }
        }
        if (looksLikeAsset(requestPath)) {
            return null;
        }
        byte[] index = load("index.html");
        return index == null ? null : new Served("index.html", index);
    }

    /** 是否「看起来像静态文件」（带扩展名）：带扩展名却没命中，就不该回退成 HTML。 */
    public static boolean looksLikeAsset(String path) {
        return path.substring(path.lastIndexOf('/') + 1).contains(".");
    }

    /** 缓存策略（按**相对路径**判断）。 */
    public static String cacheControl(String relativePath) {
        return relativePath.startsWith("assets/") ? "public, max-age=31536000, immutable" : "no-cache";
    }

    /** 极简 Content-Type 映射（够用即可，不引入 mime 库）。 */
    public static String contentType(String relativePath) {
        switch (extension(relativePath)) {
            case "html":
                return "text/html; charset=utf-8";
            case "js":
            case "mjs":
                return "text/javascript; charset=utf-8";
            case "css":
                return "text/css; charset=utf-8";
            case "json":
            case "map":
                return "application/json; charset=utf-8";
            case "svg":
                return "image/svg+xml";
            case "png":
                return "image/png";
            case "jpg":
            case "jpeg":
                return "image/jpeg";
            case "gif":
                return "image/gif";
            case "ico":
                return "image/x-icon";
            case "woff":
                return "font/woff";
            case "woff2":
                return "font/woff2";
            default:
                return "application/octet-stream";
        }
    }

    /** 去掉前导斜杠并阻止越界（`..`）；空路径与目录路径视作首页。 */
    private static String normalize(String requestPath) {
        String relative = requestPath.startsWith("/") ? requestPath.substring(1) : requestPath;
        if (relative.contains("..")) {
            return null;
        }
        return relative.isEmpty() || relative.endsWith("/") ? "index.html" : relative;
    }

    /** 先查外部目录，再查 jar 内置。 */
    private byte[] load(String relative) {
        if (externalDir != null && externalDir.isDirectory()) {
            File file = new File(externalDir, relative);
            try {
                if (file.isFile() && file.getCanonicalPath().startsWith(externalDir.getCanonicalPath())) {
                    return java.nio.file.Files.readAllBytes(file.toPath());
                }
            } catch (IOException ignored) {
                // 规范化失败即视为未命中
            }
        }
        try (InputStream stream = StaticFiles.class.getClassLoader().getResourceAsStream("static/" + relative)) {
            return stream == null ? null : stream.readAllBytes();
        } catch (IOException ex) {
            return null;
        }
    }

    private static String extension(String path) {
        int dot = path.lastIndexOf('.');
        return dot < 0 ? "" : path.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
