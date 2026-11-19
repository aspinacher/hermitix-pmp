package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S3 后端的**读写删除真跑**：对着**假对象存储**（{@link S3TestServer}）验证上传 / 读回 / 删除（幂等）、
 * 读不到 404、以及失败与参数校验分支。预签名 URL 的形态断言见 {@link S3FileStoreTests}。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
class S3FileStoreTransferTests {

    private static S3FileStore store(S3TestServer server) {
        PlatformConfig config = new PlatformConfig();
        config.fileStore = "s3";
        config.s3Endpoint = "http://127.0.0.1:" + server.port();
        config.s3Bucket = "hermitix-orbit-files";
        config.s3AccessKey = "AKIAEXAMPLE";
        config.s3SecretKey = "secret";
        config.s3Region = "us-east-1";
        config.s3PathStyle = true;
        return new S3FileStore(config);
    }

    @Test
    void transferRoundTrip() throws Exception {
        try (S3TestServer server = new S3TestServer()) {
            S3FileStore store = store(server);
            assertEquals("s3", store.backend());

            byte[] content = "hello object".getBytes(StandardCharsets.UTF_8);
            String key = store.save("ns", "f.txt", content);
            assertTrue(key.contains("f.txt"), key);
            assertArrayEquals(content, store.read(key));

            store.delete(key);
            // 删后读不到 → 1004
            assertThrows(ApiException.class, () -> store.read(key));
            // 删不存在的对象不报错（S3 语义幂等）
            store.delete("ns/none.txt");
            store.delete(null);
        }
    }

    @Test
    void failuresThrowBusinessError() throws Exception {
        try (S3TestServer server = new S3TestServer()) {
            S3FileStore store = store(server);
            server.failWith(500);
            assertThrows(ApiException.class, () -> store.save("ns", "x.txt", "x".getBytes(StandardCharsets.UTF_8)));
            assertThrows(ApiException.class, () -> store.read("ns/x.txt"));
            assertThrows(ApiException.class, () -> store.delete("ns/x.txt"));
            server.clearFail();
        }
    }

    @Test
    void emptyContentAndMissingConfig() throws Exception {
        try (S3TestServer server = new S3TestServer()) {
            S3FileStore store = store(server);
            assertThrows(ApiException.class, () -> store.save("ns", "e.txt", new byte[0]));
        }
        // 缺 S3 配置 → 构造即报错
        assertThrows(IllegalStateException.class, () -> new S3FileStore(new PlatformConfig()));
    }
}
