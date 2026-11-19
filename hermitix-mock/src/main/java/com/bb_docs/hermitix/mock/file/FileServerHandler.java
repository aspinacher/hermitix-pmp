package com.bb_docs.hermitix.mock.server.file;

import com.bb_docs.hermitix.mock.server.base.Json;
import com.bb_docs.hermitix.mock.server.base.RootedFileStore;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.handler.codec.http.DefaultFullHttpResponse;
import io.netty.handler.codec.http.FullHttpRequest;
import io.netty.handler.codec.http.FullHttpResponse;
import io.netty.handler.codec.http.HttpHeaderNames;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpResponseStatus;
import io.netty.handler.codec.http.HttpVersion;
import io.netty.handler.codec.http.QueryStringDecoder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * fileServer 文件端点（M14a，第九模式）：HTTP 文件服务——对账/报送文件的
 * 「curl 脚本拉推」联调形态。复用 M01 {@link RootedFileStore}（fileRoot 受限、
 * zip-slip 同款路径校验；文件空间与 M01 脚本 API 同根——fileServer 上传的文件
 * JOB 组脚本可直接消费）。
 *
 * <p>端点（路径前缀 {@code /files/}）：
 * <ul>
 *   <li>{@code GET /files/{path}} —— 文件存在：内容（text/plain; utf-8）；
 *       是目录：JSON 列表 {@code {"dir":..,"entries":[{"name":..,"size":..}]}}；
 *       均无：404</li>
 *   <li>{@code PUT /files/{path}} —— 上传/覆盖（body=文本；父目录自动建）；201</li>
 *   <li>{@code DELETE /files/{path}} —— 删除（仅文件）；204</li>
 * </ul>
 *
 * <p>语义边界（诚实记录）：**文本文件**（UTF-8；二进制读会坏——对账/报送场景为主，
 * 二进制按需后补）；无鉴权（同机/内网联调定位，与 __kafka/__ws 内部端点同口径）；
 * 写记 INFO（产出文件是关键动作）、读不记（高频，同 M01）。
 */
class FileServerHandler extends SimpleChannelInboundHandler<FullHttpRequest> {

    private static final Logger log = LoggerFactory.getLogger(FileServerHandler.class);

    private static final String PREFIX = "/files/";

    private final RootedFileStore fileStore;

    FileServerHandler(RootedFileStore fileStore) {
        this.fileStore = fileStore;
    }

    @Override
    protected void channelRead0(ChannelHandlerContext ctx, FullHttpRequest req) {
        String uri = req.uri();
        if (!uri.startsWith(PREFIX)) {
            send(ctx, HttpResponseStatus.NOT_FOUND,
                "{\"error\":\"路径须以 /files/ 开头（fileServer 仅提供文件端点）\"}");
            return;
        }
        String relPath = uri.substring(PREFIX.length());
        QueryStringDecoder q = new QueryStringDecoder(uri);
        if (q.parameters().containsKey("list")) {   // GET /files?list=/{dir}：显式列目录
            String dir = q.parameters().get("list").get(0);
            listDir(ctx, dir);
            return;
        }
        HttpMethod method = req.method();
        if (method == HttpMethod.GET) {
            doGet(ctx, relPath);
        } else if (method == HttpMethod.PUT) {
            doPut(ctx, relPath, req);
        } else if (method == HttpMethod.DELETE) {
            doDelete(ctx, relPath);
        } else {
            send(ctx, HttpResponseStatus.METHOD_NOT_ALLOWED,
                "{\"error\":\"fileServer 支持 GET/PUT/DELETE\"}");
        }
    }

    /** GET：文件 → 内容；目录 → JSON 列表；均无 → 404。 */
    private void doGet(ChannelHandlerContext ctx, String relPath) {
        String path = relPath.endsWith("/") ? relPath.substring(0, relPath.length() - 1) : relPath;
        if (fileStore.exists(path) && isDir(path)) {
            listDir(ctx, path);
            return;
        }
        String content = fileStore.read(path);
        if (content == null) {
            send(ctx, HttpResponseStatus.NOT_FOUND, "{\"error\":\"文件不存在: " + path + "\"}");
            return;
        }
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        FullHttpResponse resp = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1,
            HttpResponseStatus.OK, Unpooled.wrappedBuffer(bytes));
        resp.headers().set(HttpHeaderNames.CONTENT_TYPE, "text/plain; charset=utf-8");
        resp.headers().set(HttpHeaderNames.CONTENT_LENGTH, bytes.length);
        ctx.writeAndFlush(resp);   // keep-alive：Content-Length 已设，连接复用（curl 每命令独立连接亦无碍）
    }

    private boolean isDir(String relPath) {
        // RootedFileStore.list 对非目录返回空表且 exists 为真 ⇒ 目录
        List<String> names = fileStore.list(relPath);
        return !names.isEmpty() || fileStore.exists(relPath) && fileStore.read(relPath) == null;
    }

    /** 目录 → JSON 列表（name+size；仅普通文件——与 M01 list 口径一致）。 */
    private void listDir(ChannelHandlerContext ctx, String dir) {
        List<String> names = fileStore.list(dir);
        List<Map<String, Object>> entries = new ArrayList<>();
        for (String n : names) {
            String full = dir.endsWith("/") ? dir + n : dir + "/" + n;
            String content = fileStore.read(full);
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("name", n);
            e.put("size", content == null ? 0 : content.length());
            entries.add(e);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("dir", dir);
        body.put("entries", entries);
        sendJson(ctx, HttpResponseStatus.OK, body);
    }

    /** PUT：上传/覆盖（body=文本；父目录自动建——RootedFileStore.write 已处理）。 */
    private void doPut(ChannelHandlerContext ctx, String relPath, FullHttpRequest req) {
        if (relPath.isBlank() || relPath.endsWith("/")) {
            send(ctx, HttpResponseStatus.BAD_REQUEST, "{\"error\":\"PUT 需要文件路径（不能是目录）\"}");
            return;
        }
        String content = req.content().toString(StandardCharsets.UTF_8);
        boolean ok = fileStore.write(relPath, content);
        if (!ok) {
            send(ctx, HttpResponseStatus.BAD_REQUEST,
                "{\"error\":\"写入被拒（路径越出 fileRoot 或 IO 失败）\"}");
            return;
        }
        log.info("fileServer 上传: {}（{} 字符）", relPath, content.length());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("path", relPath);
        body.put("size", content.length());
        sendJson(ctx, HttpResponseStatus.CREATED, body);
    }

    /**
     * DELETE：**幂等**（文件不存在也 204——curl 脚本重复删除不报错）；仅文件
     * （RootedFileStore.delete 走 deleteIfExists；目录非空/路径越出 → false → 400）。
     */
    private void doDelete(ChannelHandlerContext ctx, String relPath) {
        boolean ok = fileStore.delete(relPath);
        if (ok) {
            send(ctx, HttpResponseStatus.NO_CONTENT, "");
        } else {
            send(ctx, HttpResponseStatus.BAD_REQUEST,
                "{\"error\":\"删除失败（目录非空/路径越出 fileRoot）\"}");
        }
    }

    private void send(ChannelHandlerContext ctx, HttpResponseStatus status, String jsonText) {
        sendJson(ctx, status, jsonText == null || jsonText.isBlank()
            ? Map.of() : rawJson(jsonText));
    }

    /** 已经是 JSON 文本的包装（404/400 的内联消息）。 */
    private static Map<String, Object> rawJson(String text) {
        try {
            return Json.MAPPER.readValue(text, Map.class);
        } catch (Exception e) {
            return Map.of("message", text);
        }
    }

    private void sendJson(ChannelHandlerContext ctx, HttpResponseStatus status, Object body) {
        byte[] bytes;
        try {
            bytes = Json.MAPPER.writeValueAsBytes(body);
        } catch (Exception e) {
            bytes = "{}".getBytes(StandardCharsets.UTF_8);
        }
        FullHttpResponse resp = new DefaultFullHttpResponse(HttpVersion.HTTP_1_1, status,
            Unpooled.wrappedBuffer(bytes));
        resp.headers().set(HttpHeaderNames.CONTENT_TYPE, "application/json; charset=utf-8");
        resp.headers().set(HttpHeaderNames.CONTENT_LENGTH, bytes.length);
        ctx.writeAndFlush(resp);   // keep-alive（同 doGet：Content-Length 已设）
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        log.warn("fileServer 连接异常，关闭: {}", cause.toString());
        ctx.close();
    }
}
