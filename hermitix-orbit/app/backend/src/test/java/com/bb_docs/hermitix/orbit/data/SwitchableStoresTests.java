package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * **运行期切换**缓存 / 文件存储后端：改「基础配置」的开关与地址后 {@code reload()} 即时生效——
 * 缓存 进程内 ↔ Redis（对着 {@link RedisTestServer}）、文件 本地 ↔ S3（对着 {@link S3TestServer}）。
 *
 * <p>用**假配置库**（内存 Map）隔离 DB，只验「配置 → 后端重建」这条链路。</p>
 *
 * @author aspinacher
 * @since 2026-10-15
 */
class SwitchableStoresTests {

    /** 内存版配置库：只 override 读，避免依赖真实 sys_config 表。 */
    private static final class FakeConfig extends SystemConfigStore {
        private final Map<String, String> values = new HashMap<>();

        FakeConfig() {
            super(null);
        }

        void set(String key, String value) {
            values.put(key, value);
        }

        @Override
        public String get(String key) {
            return values.get(key);
        }

        @Override
        public String get(String key, String fallback) {
            return values.getOrDefault(key, fallback);
        }
    }

    private static PlatformConfig baseConfig(Path uploadDir) {
        PlatformConfig config = new PlatformConfig();
        // 显式清空，避免本机环境变量（REDIS_URL / FILE_STORE）干扰
        config.redisUrl = null;
        config.fileStore = "local";
        config.uploadDir = uploadDir.toString();
        config.cacheKeyPrefix = "t:";
        return config;
    }

    @Test
    void cacheSwitchesMemoryAndRedis() throws Exception {
        try (RedisTestServer redis = new RedisTestServer()) {
            FakeConfig store = new FakeConfig();
            Path dir = TestTemp.dir("switchable-cache");
            SwitchableCacheStore cache = new SwitchableCacheStore(baseConfig(dir), store);

            assertEquals("memory", cache.backend());
            cache.put("k", "v", 0);
            assertEquals("v", cache.get("k"));

            // 开 Redis（地址指向假服务器）→ reload 即时切换
            store.set("cache.redis.enabled", "true");
            store.set("cache.redis.url", redis.url("0"));
            cache.reload();
            assertEquals("redis", cache.backend());
            cache.put("k2", "v2", 0);
            assertEquals("v2", cache.get("k2"));

            // 关开关 → 回落到进程内
            store.set("cache.redis.enabled", "false");
            cache.reload();
            assertEquals("memory", cache.backend());
        }
    }

    @Test
    void fileStoreSwitchesLocalAndS3() throws Exception {
        try (S3TestServer s3 = new S3TestServer()) {
            FakeConfig store = new FakeConfig();
            Path dir = TestTemp.dir("switchable-files");
            SwitchableFileStore files = new SwitchableFileStore(baseConfig(dir), store);

            assertEquals("local", files.backend());
            byte[] content = "hello".getBytes(StandardCharsets.UTF_8);
            String localKey = files.save("ns", "f.txt", content);
            assertArrayEquals(content, files.read(localKey));

            // 开对象存储（指向假 S3）→ reload 即时切换
            store.set("storage.s3.enabled", "true");
            store.set("storage.s3.endpoint", "http://127.0.0.1:" + s3.port());
            store.set("storage.s3.bucket", "hermitix-orbit-files");
            store.set("storage.s3.accessKey", "ak");
            store.set("storage.s3.secretKey", "sk");
            files.reload();
            assertEquals("s3", files.backend());
            String s3Key = files.save("ns", "g.txt", content);
            assertArrayEquals(content, files.read(s3Key));

            // 关开关 → 回落到本地
            store.set("storage.s3.enabled", "false");
            files.reload();
            assertEquals("local", files.backend());
        }
    }

    @Test
    void badS3ConfigKeepsPreviousBackend() throws Exception {
        // 配置**残缺**（没填端点/密钥）→ 仍只 warn + 保留原后端，不让"保存配置"失败——
        // 「先开开关、后面再填地址」是合理的中间态。S-170 的拒绝启用只针对**探活不过**。
        FakeConfig store = new FakeConfig();
        Path dir = TestTemp.dir("switchable-bad");
        SwitchableFileStore files = new SwitchableFileStore(baseConfig(dir), store);
        store.set("storage.s3.enabled", "true");   // 无 endpoint/bucket/密钥
        files.reload();
        assertEquals("local", files.backend());
    }

    /**
     * S-170：**凭据被拒就拒绝切换**（不再静默生效）。
     *
     * <p>假 S3 的 `failWith(403)` 让探活拿到 401/403 → 新旧契约的分界线：
     * 旧行为是 warn + 保留原后端（错凭据照样生效，故障推到首次上传）；
     * 新行为是**抛错**，让「保存配置」当场失败。</p>
     */
    @Test
    void credentialRefusalRejectsSwitch() throws Exception {
        FakeConfig store = new FakeConfig();
        Path dir = TestTemp.dir("switchable-403");
        SwitchableFileStore files = new SwitchableFileStore(baseConfig(dir), store);
        try (S3TestServer s3 = new S3TestServer()) {
            s3.failWith(403);   // 凭据被拒（InvalidAccessKeyId 那一类）
            store.set("storage.s3.enabled", "true");
            store.set("storage.s3.endpoint", "http://127.0.0.1:" + s3.port());
            store.set("storage.s3.bucket", "hermitix-orbit-files");
            store.set("storage.s3.accessKey", "ak");
            store.set("storage.s3.secretKey", "sk");
            IllegalStateException ex = assertThrows(IllegalStateException.class, files::reload);
            assertTrue(ex.getMessage().contains("accessKey") || ex.getMessage().contains("凭据"),
                    "报错应说明是凭据问题：" + ex.getMessage());
            assertEquals("local", files.backend(), "拒绝切换后仍留在原后端");
        }
    }

    /**
     * **启动期不抛**：构造时坏凭据在库里也不能让应用起不来——
     * "因对象存储凭据错而整站不可用"比"启动后首条读写再报"更糟。
     */
    @Test
    void bootingToleratesBadCredentials() throws Exception {
        FakeConfig store = new FakeConfig();
        Path dir = TestTemp.dir("switchable-boot");
        try (S3TestServer s3 = new S3TestServer()) {
            s3.failWith(403);
            store.set("storage.s3.enabled", "true");
            store.set("storage.s3.endpoint", "http://127.0.0.1:" + s3.port());
            store.set("storage.s3.bucket", "hermitix-orbit-files");
            store.set("storage.s3.accessKey", "ak");
            store.set("storage.s3.secretKey", "sk");
            // 构造不抛；启动期沿用原后端
            SwitchableFileStore files = new SwitchableFileStore(baseConfig(dir), store);
            assertEquals("local", files.backend());
            // 但**构造之后**的 reload 仍严格执行（保存配置路径）
            assertThrows(IllegalStateException.class, files::reload);
        }
    }
}
