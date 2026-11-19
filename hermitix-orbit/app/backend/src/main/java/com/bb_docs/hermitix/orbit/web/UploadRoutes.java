package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.data.SysUploadStore;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.RawBytes;

import java.security.SecureRandom;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * **编辑器上传**：长文本（Markdown）里的**插图与任意格式附件**。
 *
 * <p>两条接口（内核特性，零插件也在）：</p>
 * <ol>
 *   <li>`POST /api/v1/me/uploads`（**登录即可**）：multipart 字段 `file` → 落 {@link com.bb_docs.hermitix.orbit.data.FileStore}
 *       → 记一行 `sys_upload`（**长随机 token → 存储键**）→ 回 `{token, url, filename, contentType, size}`。</li>
 *   <li>`GET /api/v1/public/files/{token}`（**匿名**）：按 token 取字节原样回。**为什么匿名**：Markdown 里的
 *       图片/附件是 `<img src>` / `<a href>`，浏览器发不出 `Authorization` 头——只能靠 **URL 里不可猜的 token**
 *       做访问控制（与看板公开分享同思路）。因此**不下发真实存储键**。</li>
 * </ol>
 *
 * <p>不限图片：任意格式都可上传；编辑器按类型决定**内联展示**（图片）还是**附件链接**（其它）。</p>
 *
 * @author aspinacher
 * @since 2026-10-15
 */
public final class UploadRoutes {

    /** 单文件上限（编辑器附件场景足够，防滥用）。 */
    private static final long MAX_BYTES = 20L * 1024 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private final SysUploadStore uploads;

    public UploadRoutes(SysUploadStore uploads) {
        this.uploads = uploads;
    }

    /** 注册上传相关路由。 */
    public void register(Router router) {
        router.add("POST", "/api/v1/me/uploads", this::upload);
        router.addPublic("GET", "/api/v1/public/files/{token}", this::serve);
    }

    private Object upload(ScriptContext ctx) {
        MultiPartForm.UploadedFile file = ctx.request.file("file");
        if (file == null) {
            return ctx.error(1001, "请上传文件（表单字段名 file）");
        }
        byte[] content = file.content;
        if (content == null || content.length == 0) {
            return ctx.error(1001, "文件内容为空");
        }
        if (content.length > MAX_BYTES) {
            return ctx.error(1001, "文件过大（上限 " + MAX_BYTES / 1024 / 1024 + "MB）");
        }
        String filename = safeName(file.fileName);
        String contentType = contentTypeOf(filename);
        String token = newToken(32);
        // 存储键按 token 前两位分片，避免单目录堆太多文件；真实键不下发
        String stored = ctx.files.save("uploads/" + token.substring(0, 2) + "/", filename, content);
        uploads.insert(token, stored, filename, contentType, content.length,
                ctx.user == null ? null : String.valueOf(ctx.user.get("username")), ctx.now());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("token", token);
        result.put("url", "/api/v1/public/files/" + token);
        result.put("filename", filename);
        result.put("contentType", contentType);
        result.put("size", content.length);
        return ctx.ok(result);
    }

    private Object serve(ScriptContext ctx) {
        String token = ctx.request.pathVar("token");
        if (token == null || token.isEmpty()) {
            return ctx.error(1004, "缺少文件标识");
        }
        Map<String, Object> row = uploads.byToken(token);
        if (row == null) {
            return ctx.error(1004, "文件不存在");
        }
        byte[] bytes;
        try {
            bytes = ctx.files.read(String.valueOf(row.get("storedKey")));
        } catch (Exception ex) {
            return ctx.error(1004, "文件不可读：" + ex.getMessage());
        }
        String contentType = row.get("contentType") == null
                ? "application/octet-stream" : String.valueOf(row.get("contentType"));
        return new RawBytes(200, contentType, bytes);
    }

    /**
     * 只留**基名**、去掉路径分隔符与控制字符，避免目录穿越与超长名。
     *
     * <p>公开：制品库插件（{@code com.bb_docs.hermitix.orbit.artifact.ArtifactHandler}）落同一个
     * {@code FileStore}，上传的文件名必须经同一道清洗。**同一道清洗只有一份定义**——
     * 复制一份到插件里，两边迟早会漂移（这边修了个穿越，那边还漏着）。</p>
     */
    public static String safeName(String raw) {
        if (raw == null) {
            return "file";
        }
        String name = raw.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("[\\p{Cntrl}]", "").trim();
        if (name.isEmpty()) {
            return "file";
        }
        return name.length() > 180 ? name.substring(name.length() - 180) : name;
    }

    /** 按扩展名猜 MIME（图片内联展示要用对 `image/*`；其余给下载用的通用类型）。 */
    static String contentTypeOf(String filename) {
        String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot + 1);
        return switch (ext) {
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            case "bmp" -> "image/bmp";
            case "svg" -> "image/svg+xml";
            case "ico" -> "image/x-icon";
            case "pdf" -> "application/pdf";
            case "txt", "log" -> "text/plain; charset=utf-8";
            case "md" -> "text/markdown; charset=utf-8";
            case "csv" -> "text/csv; charset=utf-8";
            case "json" -> "application/json; charset=utf-8";
            case "xml" -> "application/xml; charset=utf-8";
            case "zip" -> "application/zip";
            case "gz" -> "application/gzip";
            case "doc" -> "application/msword";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "xls" -> "application/vnd.ms-excel";
            case "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "ppt" -> "application/vnd.ms-powerpoint";
            case "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            default -> "application/octet-stream";
        };
    }

    /** `n` 个十六进制字符的随机 token（不可猜即可，够长）。 */
    private static String newToken(int n) {
        char[] chars = new char[n];
        for (int i = 0; i < n; i++) {
            chars[i] = HEX[RANDOM.nextInt(HEX.length)];
        }
        return new String(chars);
    }
}
