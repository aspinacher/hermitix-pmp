package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/**
 * S3 预签名下载的**真机联测**（V2-2）：起一份对象存储（本地 rustfs）后，`save → 预签名 → 直连 GET → 字节一致`。
 *
 * <p>配了 {@code S3_TEST_ENDPOINT} 才运行（CI / 日常未配对象存储时自动跳过）——其余 S3 相关的单测是
 * 不连网的形态断言（见 {@link S3FileStoreTests}）。</p>
 *
 * <p>本地跑法：<br>
 * {@code docker run -d -p 9000:9000 -e RUSTFS_ACCESS_KEY=rustfsadmin -e RUSTFS_SECRET_KEY=rustfsadmin rustfs/rustfs:latest}<br>
 * 然后 {@code S3_TEST_ENDPOINT=http://127.0.0.1:9000 mvn -Dtest=S3FileStoreLiveTests test}</p>
 */
@EnabledIfEnvironmentVariable(named = "S3_TEST_ENDPOINT", matches = ".+")
class S3FileStoreLiveTests {

    @Test
    void 预签名URL可直连下载到相同字节() throws Exception {
        PlatformConfig config = new PlatformConfig();
        config.fileStore = "s3";
        config.s3Endpoint = System.getenv("S3_TEST_ENDPOINT");
        config.s3Bucket = System.getenv().getOrDefault("S3_TEST_BUCKET", "hermitix-orbit-files");
        config.s3AccessKey = System.getenv().getOrDefault("S3_TEST_ACCESS_KEY", "rustfsadmin");
        config.s3SecretKey = System.getenv().getOrDefault("S3_TEST_SECRET_KEY", "rustfsadmin");
        config.s3Region = System.getenv().getOrDefault("S3_TEST_REGION", "us-east-1");
        config.s3PathStyle = true;

        S3FileStore store = new S3FileStore(config);
        byte[] content = "直取大文件 OK 12345".getBytes(StandardCharsets.UTF_8);
        String key = store.save("v2-2", "big.jmx", content);

        String url = store.presignGet(key, 300);
        HttpResponse<byte[]> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create(url)).GET().build(),
                HttpResponse.BodyHandlers.ofByteArray());

        assertArrayEquals(content, response.body(),
                "预签名直连下载的字节应与上传一致（HTTP " + response.statusCode() + "）");
        store.delete(key);
    }
}
