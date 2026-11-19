package com.bb_docs.hermitix.orbit.web;


import java.nio.ByteBuffer;

/**
 * **静态资源与页面托管**（S-232 P1 的拆分：从 {@link RequestHandler} 里独立出来）。
 *
 * <p>为什么独立：请求管线类只该管「路由 → 权限 → 处理器」这条主线，
 * 静态资源托管是**另一件事**（外部目录优先 / jar 内置兜底 / SPA 回退 / 缓存分层），
 * 混在一起会让两边都超行数上限。</p>
 *
 * @author aspinacher
 * @since 2026-11-09
 */
final class StaticResourceHandler {

    private final StaticFiles staticFiles;

    StaticResourceHandler(StaticFiles staticFiles) {
        this.staticFiles = staticFiles;
    }

    /**
     * 托管页面与静态资源。
     *
     * @param request 当前请求（{@code /api/**} 不在此处理——由上层判定）
     * @param sink 引擎无关响应写出面
     * @return 恒为 {@code true}（本处理器总是自己应答）
     */
    boolean serve(ServerRequest request, HttpResponseSink sink) {
        if (!"GET".equals(request.method) && !"HEAD".equals(request.method)) {
            writeError(sink, 405, "方法不支持");
            return true;
        }
        if (!staticFiles.available()) {
            writeError(sink, 404, "前端页面未托管（可用外部目录或随 jar 构建页面）");
            return true;
        }
        StaticFiles.Served served = staticFiles.resolve(request.path);
        if (served == null) {
            writeError(sink, 404, "资源不存在：" + request.path);
            return true;
        }
        sink.setStatus(200);
        sink.putHeader("Content-Type", StaticFiles.contentType(served.path));
        sink.putHeader("Cache-Control", StaticFiles.cacheControl(served.path));
        sink.write(true, ByteBuffer.wrap(served.content), null, null);
        return true;
    }

    /** 回一个 JSON 错误信封（与接口的错误格式一致，前端才能统一处理）。 */
    private void writeError(HttpResponseSink sink, int status, String message) {
        byte[] bytes = ("{\"code\":1004,\"message\":\"" + message.replace("\"", "'") + "\",\"data\":null}")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        sink.setStatus(status);
        sink.putHeader("Content-Type", "application/json; charset=utf-8");
        sink.write(true, ByteBuffer.wrap(bytes), null, null);
    }
}
