package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S3 后端的**预签名下载 URL**（V2-2）：路径式寻址 + SigV4 查询签名，结构正确且随输入变化。
 *
 * <p>不连真实对象存储——构造 store 后调**包内可见**的 {@code presignGet(key, ttl, now)}（注入固定时钟），
 * 断言 URL 形态与签名的确定性。**真机联测**见 {@link S3FileStoreLiveTests}（配了 S3_TEST_ENDPOINT 才跑）。</p>
 */
class S3FileStoreTests {

    /** 端点写 `127.0.0.1:1`——连接被拒，构造时的 ensureBucket 快速失败、不挂起。 */
    private static S3FileStore store() {
        PlatformConfig config = new PlatformConfig();
        config.fileStore = "s3";
        config.s3Endpoint = "http://127.0.0.1:1";
        config.s3Bucket = "hermitix-orbit-files";
        config.s3AccessKey = "AKIAEXAMPLE";
        config.s3SecretKey = "secret";
        config.s3Region = "us-east-1";
        config.s3PathStyle = true;
        return new S3FileStore(config);
    }

    @Test
    void 预签名URL结构正确且含签名字段() {
        String url = store().presignGet("perf/1/login.jmx", 300,
                Instant.parse("2026-10-12T00:00:00Z"));
        assertTrue(url.startsWith("http://127.0.0.1:1/hermitix-orbit-files/perf/1/login.jmx?"), url);
        assertTrue(url.contains("X-Amz-Algorithm=AWS4-HMAC-SHA256"), url);
        assertTrue(url.contains("X-Amz-Expires=300"), url);
        assertTrue(url.contains("X-Amz-SignedHeaders=host"), url);
        assertTrue(url.contains("X-Amz-Date=20261012T000000Z"), url);
        assertTrue(url.contains("X-Amz-Credential=AKIAEXAMPLE%2F20261012%2Fus-east-1%2Fs3%2Faws4_request"), url);
        String signature = url.substring(url.indexOf("X-Amz-Signature=") + "X-Amz-Signature=".length());
        assertTrue(signature.matches("[0-9a-f]{64}"), "签名应是 64 位小写十六进制：" + signature);
    }

    @Test
    void 预签名确定且随输入变化() {
        S3FileStore store = store();
        Instant now = Instant.parse("2026-10-12T00:00:00Z");
        String base = store.presignGet("perf/1/login.jmx", 300, now);
        assertEquals(base, store.presignGet("perf/1/login.jmx", 300, now), "同时刻同输入应一致");
        assertFalse(base.equals(store.presignGet("perf/2/other.jmx", 300, now)), "换 key 签名应不同");
        assertFalse(base.equals(store.presignGet("perf/1/login.jmx", 600, now)), "换有效期签名应不同");
    }

    @Test
    void 有效期被夹到上限() {
        // TTL 上限 1 小时：给一天也只签 1800/3600——故意暴露上限值，改动这里要同步注释
        String url = store().presignGet("k", 86400, Instant.parse("2026-10-12T00:00:00Z"));
        assertTrue(url.contains("X-Amz-Expires=3600"), url);
    }

    @Test
    void 空key返回null() {
        assertNull(store().presignGet(null, 300, Instant.now()));
        assertNull(store().presignGet("", 300, Instant.now()));
    }

    /**
     * 凭据类拒绝的判定（S-170）：401 / 403 必须与「桶已存在 / 其它失败」分开——
     * 2026-11-01 accessKey 被写成平台登录名时 rustfs 回的正是 403，而旧代码把它和
     * 「无权限」「桶已存在」混在同一档 warn 里，看不出该去改凭据，故障藏到首次上传才炸。
     */
    @Test
    void 凭据拒绝与其它失败分开判() {
        assertTrue(S3FileStore.isCredentialRefusal(401));
        assertTrue(S3FileStore.isCredentialRefusal(403));
        // 409 = 桶已存在（幂等建桶的正常返回），不能算凭据问题
        assertFalse(S3FileStore.isCredentialRefusal(409));
        assertFalse(S3FileStore.isCredentialRefusal(404));
        // 5xx 是服务端 / 网络问题，也不是凭据
        assertFalse(S3FileStore.isCredentialRefusal(500));
        assertFalse(S3FileStore.isCredentialRefusal(503));
        // 2xx 成功更不是
        assertFalse(S3FileStore.isCredentialRefusal(200));
    }
}
