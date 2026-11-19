package com.bb_docs.hermitix.mock.server.file;

import com.bb_docs.hermitix.mock.server.base.RootedFileStore;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.http.DefaultFullHttpRequest;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpRequestEncoder;
import io.netty.handler.codec.http.HttpResponseDecoder;
import io.netty.handler.codec.http.HttpServerCodec;
import io.netty.handler.codec.http.HttpVersion;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * fileServer 端点测试（M14a）：真 RootedFileStore（临时 fileRoot）+ HTTP pipeline——
 * 上传/下载/列表/删除/路径逃逸拒做/404。联调形态：curl 上传 → JOB 消费 → 下载。
 */
class FileServerTest {

    @TempDir
    Path tempDir;

    private RootedFileStore fileStore;
    private EmbeddedChannel http;

    @BeforeEach
    void setUp() {
        fileStore = new RootedFileStore(tempDir.resolve("files"));
        http = new EmbeddedChannel(new HttpServerCodec(), new HttpObjectAggregator(16 * 1024 * 1024),
            new FileServerHandler(fileStore));
    }

    @AfterEach
    void tearDown() {
        http.finishAndReleaseAll();
    }

    /** 手写 HTTP 请求字节（同 HttpLuaScriptTest 的教训：encoder 路径 body 会丢）。 */
    private io.netty.handler.codec.http.FullHttpResponse send(String method, String uri, String body) {
        byte[] bodyBytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        String raw = method + " " + uri + " HTTP/1.1\r\n"
            + "Host: localhost\r\n"
            + "Content-Length: " + bodyBytes.length + "\r\n"
            + "\r\n";
        ByteBuf bytes = Unpooled.buffer();
        bytes.writeBytes(raw.getBytes(StandardCharsets.UTF_8));
        bytes.writeBytes(bodyBytes);
        http.writeInbound(bytes.retain());
        bytes.release();
        // 响应异步写——轮询收齐
        long deadline = System.currentTimeMillis() + 3000;
        ByteBuf all = null;
        while (System.currentTimeMillis() < deadline) {
            http.runPendingTasks();
            Object out = http.readOutbound();
            if (out instanceof ByteBuf b) {
                all = b;
                break;
            }
            if (out != null) {
                io.netty.util.ReferenceCountUtil.release(out);
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (all == null || all.readableBytes() == 0) {
            return null;
        }
        EmbeddedChannel dec = new EmbeddedChannel(new HttpResponseDecoder(),
            new HttpObjectAggregator(65536));
        Object resp = null;
        try {
            dec.writeInbound(all);
            dec.runPendingTasks();
            resp = dec.readInbound();
        } finally {
            try {
                dec.finishAndReleaseAll();
            } catch (Exception ignored) {
            }
        }
        return resp instanceof io.netty.handler.codec.http.FullHttpResponse r ? r : null;
    }

    @Test
    @DisplayName("PUT 上传 → 落 fileRoot；GET 下载同内容；文件物理存在于 files/ 下")
    void putThenGetRoundTrip() throws Exception {
        var put = send("PUT", "/files/recon/day1.txt", "REC-20261114,CNY,1500.00");
        assertNotNull(put, "PUT 应有响应");
        assertEquals(201, put.status().code(), "上传应 201");
        put.release();

        // 物理落盘（fileRoot = tempDir/files）
        assertTrue(Files.exists(tempDir.resolve("files/recon/day1.txt")), "应落 fileRoot");

        var get = send("GET", "/files/recon/day1.txt", null);
        assertNotNull(get);
        assertEquals(200, get.status().code());
        assertEquals("REC-20261114,CNY,1500.00", get.content().toString(StandardCharsets.UTF_8));
        get.release();
    }

    @Test
    @DisplayName("GET 目录 → JSON 列表（entries 带 name/size）")
    void listDirAsJson() throws Exception {
        fileStore.write("batch/a.txt", "AAA");
        fileStore.write("batch/b.txt", "BBBB");
        var resp = send("GET", "/files/batch/", null);
        assertNotNull(resp);
        assertEquals(200, resp.status().code());
        String body = resp.content().toString(StandardCharsets.UTF_8);
        assertTrue(body.contains("\"dir\":\"batch\""), body);
        assertTrue(body.contains("\"name\":\"a.txt\""), body);
        assertTrue(body.contains("\"size\":3"), body);
        assertTrue(body.contains("\"size\":4"), body);
        resp.release();
    }

    @Test
    @DisplayName("DELETE 幂等：删除后 GET 404，重复删除仍 204")
    void deleteThenGet404() throws Exception {
        fileStore.write("tmp/x.txt", "X");
        var del = send("DELETE", "/files/tmp/x.txt", null);
        assertNotNull(del);
        assertEquals(204, del.status().code(), "删除应 204");
        del.release();
        assertFalse(Files.exists(tempDir.resolve("files/tmp/x.txt")));

        var del2 = send("DELETE", "/files/tmp/x.txt", null);
        assertEquals(204, del2.status().code(), "重复删除应幂等 204");
        del2.release();

        var get = send("GET", "/files/tmp/x.txt", null);
        assertEquals(404, get.status().code(), "删除后 GET 应 404");
        get.release();
    }

    @Test
    @DisplayName("路径逃逸：/files/../secret 拒做（不落 fileRoot 外）")
    void pathEscapeRejected() throws Exception {
        var put = send("PUT", "/files/../secret.txt", "EVIL");
        assertNotNull(put);
        assertEquals(400, put.status().code(), "路径逃逸应拒（RootedFileStore 判据）");
        put.release();
        assertFalse(Files.exists(tempDir.resolve("secret.txt")), "fileRoot 外不应有文件");
    }

    @Test
    @DisplayName("非 /files/ 前缀 → 404（fileServer 仅文件端点）")
    void otherPrefix404() throws Exception {
        var resp = send("GET", "/other", null);
        assertEquals(404, resp.status().code());
        resp.release();
    }
}
