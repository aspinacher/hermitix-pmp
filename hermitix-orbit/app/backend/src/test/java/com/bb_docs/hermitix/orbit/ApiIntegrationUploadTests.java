package com.bb_docs.hermitix.orbit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 编辑器上传：长文本（Markdown）里的**插图与任意格式附件**——登录上传 → 拿 token/URL →
 * **匿名**按 URL 取回（Markdown 的 `<img>`/`<a>` 发不出 Authorization 头，只能靠 URL 里的 token）。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
class ApiIntegrationUploadTests extends ApiIntegrationBase {

    @BeforeAll
    static void startServer() throws Exception {
        boot();
    }

    @AfterAll
    static void stopServer() throws Exception {
        shutdown();
    }

    @Test
    void uploadImageAndAttachmentThenAnonymousDownload() throws Exception {
        // 图片：内联要能拿到 image/* 类型
        byte[] png = new byte[]{(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};
        HttpResponse<String> up = sendMultipart("/api/v1/me/uploads", "diagram.png", png, map());
        assertEquals(0, json(up).get("code"), up.body());
        Map<String, Object> image = data(up);
        String imageUrl = (String) image.get("url");
        assertEquals("image/png", image.get("contentType"));
        assertEquals(png.length, ((Number) image.get("size")).intValue());
        assertTrue(imageUrl.startsWith("/api/v1/public/files/"), imageUrl);

        // **匿名**取回：200 + 正确类型（Markdown 里的 <img> 就这么访问）
        HttpResponse<String> imageGet = sendAnon("GET", imageUrl);
        assertEquals(200, imageGet.statusCode());
        assertTrue(imageGet.headers().firstValue("Content-Type").orElse("").startsWith("image/png"));

        // 任意格式附件：文本 → text/plain，内容原样
        HttpResponse<String> textUp = sendMultipart("/api/v1/me/uploads", "notes.txt",
                "hello attachment".getBytes(StandardCharsets.UTF_8), map());
        Map<String, Object> text = data(textUp);
        assertEquals("text/plain; charset=utf-8", text.get("contentType"));
        HttpResponse<String> textGet = sendAnon("GET", (String) text.get("url"));
        assertEquals(200, textGet.statusCode());
        assertEquals("hello attachment", textGet.body());

        // 空文件 → 1001；未知 token → 1004
        assertEquals(1001, json(sendMultipart("/api/v1/me/uploads", "empty.txt", new byte[0], map())).get("code"));
        assertEquals(1004, json(sendAnon("GET", "/api/v1/public/files/deadbeefdeadbeef")).get("code"));
    }
}
