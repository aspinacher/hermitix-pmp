package com.bb_docs.hermitix.orbit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 项目级对象存储：项目可配自有存储（覆盖项 + 逐字段回落全局），未配置则完全等同全局；
 * 密钥不回传；写权限限「ADMIN 或项目 MAINTAINER」。
 *
 * @author aspinacher
 * @since 2026-10-16
 */
class ApiIntegrationProjectStorageTests extends ApiIntegrationBase {

    private static final String STORAGE = "/api/v1/projects/pay/storage";

    @BeforeAll
    static void startServer() throws Exception {
        boot();
    }

    @AfterAll
    static void stopServer() throws Exception {
        shutdown();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> effective(Map<String, Object> storageResponse) {
        return (Map<String, Object>) storageResponse.get("effective");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> overrides(Map<String, Object> storageResponse) {
        return (Map<String, Object>) storageResponse.get("overrides");
    }

    @Test
    void configureOverrideAndFallback() throws Exception {
        // 初始：项目没配 → 覆盖为空、无密钥；生效值 = 全局（默认本地磁盘）
        Map<String, Object> initial = data(send("GET", STORAGE, null));
        assertTrue(overrides(initial).isEmpty(), "初始不应有覆盖项：" + initial);
        assertEquals(false, initial.get("secretSet"));
        assertEquals("local", effective(initial).get("storage.backend"));

        // 配一套项目级 S3
        Map<String, Object> put = data(send("PUT", STORAGE, map(
                "storage.s3.enabled", "true",
                "storage.s3.endpoint", "http://proj-minio:9000",
                "storage.s3.bucket", "proj-bucket",
                "storage.s3.region", "us-east-1",
                "storage.s3.accessKey", "pak",
                "storage.s3.secretKey", "psk")));
        assertEquals("s3", effective(put).get("storage.backend"), put.toString());
        assertEquals("proj-bucket", effective(put).get("storage.s3.bucket"));

        // 读回：覆盖项含桶、**不含密钥**；secretSet=true
        Map<String, Object> got = data(send("GET", STORAGE, null));
        assertEquals("proj-bucket", overrides(got).get("storage.s3.bucket"));
        assertFalse(overrides(got).containsKey("storage.s3.secretKey"), "密钥不应回传");
        assertEquals(true, got.get("secretSet"));
        assertEquals("s3", effective(got).get("storage.backend"));

        // 空值 = 清除该项 → 回落全局
        Map<String, Object> cleared = data(send("PUT", STORAGE, map("storage.s3.enabled", "")));
        assertEquals("local", effective(cleared).get("storage.backend"));

        // 全清 → 回到「没配」状态
        data(send("PUT", STORAGE, map(
                "storage.s3.endpoint", "", "storage.s3.bucket", "", "storage.s3.region", "",
                "storage.s3.accessKey", "", "storage.s3.secretKey", "")));
        Map<String, Object> back = data(send("GET", STORAGE, null));
        assertTrue(overrides(back).isEmpty(), "全清后应无覆盖项：" + back);
        assertEquals(false, back.get("secretSet"));
    }

    @Test
    void nonMaintainerForbidden() throws Exception {
        long user = create("POST", "/api/v1/users", map("username", "storageviewer",
                "password", "Sv@123456", "nickname", "存储旁观", "roles", List.of()));
        assertOk("POST", "/api/v1/projects/pay/members", map("userId", user, "projectRole", "CONTRIBUTOR"));
        String viewerToken = (String) data(send("POST", "/api/v1/auth/login",
                map("username", "storageviewer", "password", "Sv@123456"))).get("accessToken");

        // 项目成员（非 MAINTAINER）读写项目存储配置均 403
        assertEquals(1003, json(sendAs("PUT", STORAGE, viewerToken,
                map("storage.s3.bucket", "x"))).get("code"));
        assertEquals(1003, json(sendAs("GET", STORAGE, viewerToken, null)).get("code"));

        assertOk("DELETE", "/api/v1/projects/pay/members/" + user, null);
    }
}
