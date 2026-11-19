package com.bb_docs.hermitix.orbit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 缺陷附件（任意格式）：先经**内核上传口**落库拿 token，再关联到缺陷；列表回匿名可取回的 URL；
 * 可删除；缺陷不存在 / 缺 token 分别 1004 / 1001。
 *
 * @author aspinacher
 * @since 2026-10-16
 */
class ApiIntegrationDefectAttachmentTests extends ApiIntegrationBase {

    @BeforeAll
    static void startServer() throws Exception {
        boot();
    }

    @AfterAll
    static void stopServer() throws Exception {
        shutdown();
    }

    @Test
    @SuppressWarnings("unchecked")
    void attachListDownloadAndRemove() throws Exception {
        long defect = create("POST", F + "/defects", map("title", "带附件的缺陷"));

        // 1) 经内核上传口拿 token
        Map<String, Object> uploaded = data(sendMultipart("/api/v1/me/uploads", "run.log",
                "log-line".getBytes(StandardCharsets.UTF_8), map()));
        String token = (String) uploaded.get("token");

        // 2) 关联到缺陷
        long attachment = create("POST", F + "/defects/" + defect + "/attachments",
                map("token", token, "filename", "run.log", "contentType", "text/plain", "size", 8));

        // 3) 列表：带匿名可取回的 url
        List<Map<String, Object>> attachments = (List<Map<String, Object>>) json(
                send("GET", F + "/defects/" + defect + "/attachments", null)).get("data");
        assertEquals(1, attachments.size(), attachments.toString());
        assertEquals("/api/v1/public/files/" + token, attachments.get(0).get("url"));
        assertEquals(200, sendAnon("GET", (String) attachments.get(0).get("url")).statusCode());

        // 4) 删除 → 列表空
        assertOk("DELETE", F + "/defects/" + defect + "/attachments/" + attachment, null);
        assertEquals(0, ((List<?>) json(send("GET", F + "/defects/" + defect + "/attachments", null)).get("data")).size());

        // 5) 缺陷不存在 1004；缺 token 1001
        assertEquals(1004, json(send("POST", F + "/defects/999999/attachments", map("token", "x"))).get("code"));
        assertEquals(1001, json(send("POST", F + "/defects/" + defect + "/attachments", map())).get("code"));
    }
}
