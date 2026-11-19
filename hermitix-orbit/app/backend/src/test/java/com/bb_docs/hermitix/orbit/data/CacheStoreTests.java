package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 缓存：进程内后端读写删 / 过期、后端选择与**降级**。
 *
 * <p>Redis 后端需要真实实例，不在这里跑；这里钉住「按配置选后端」「连不上降级为进程内」
 * 与「进程内后端基本正确性」。Redis 的运行期降级（单次操作失败按未命中）由
 * {@link RedisCacheStore} 内部 try/catch 保证。</p>
 *
 * @author aspinacher
 * @since 2026-10-08
 */
class CacheStoreTests {

    @Test
    void memoryStoreRoundTripAndEvict() {
        CacheStore store = new MemoryCacheStore();
        assertEquals("memory", store.backend());
        assertTrue(!store.shared());
        assertNull(store.get("missing"));

        store.put("k", "v", 0);
        assertEquals("v", store.get("k"));

        store.evict("k");
        assertNull(store.get("k"));
    }

    @Test
    void memoryStoreTtlExpires() throws Exception {
        CacheStore store = new MemoryCacheStore();
        store.put("k", "v", 1);
        assertEquals("v", store.get("k"));
        Thread.sleep(1_150);
        assertNull(store.get("k"), "1 秒 TTL 过后应过期");
    }

    @Test
    void memoryStoreOverwrites() {
        CacheStore store = new MemoryCacheStore();
        store.put("k", "v1", 0);
        store.put("k", "v2", 0);
        assertEquals("v2", store.get("k"));
    }

    @Test
    void defaultsToMemoryWhenNoRedisUrl() {
        PlatformConfig config = new PlatformConfig();
        config.redisUrl = null;
        assertEquals("memory", CacheStores.create(config).backend());

        PlatformConfig blank = new PlatformConfig();
        blank.redisUrl = "   ";
        assertEquals("memory", CacheStores.create(blank).backend());
    }

    @Test
    void degradesToMemoryWhenRedisUnreachable() {
        PlatformConfig config = new PlatformConfig();
        // 1 号端口无人监听：探活失败，工厂必须**降级**而不是拦启动
        config.redisUrl = "redis://127.0.0.1:1";
        config.redisTimeoutMs = 300;
        CacheStore store = CacheStores.create(config);
        assertEquals("memory", store.backend());
    }

    @Test
    void rejectsUnsupportedRedisScheme() {
        // 只认 redis:// 与 rediss://；写错了要明确报错，便于排查
        assertThrows(IllegalArgumentException.class,
                () -> new RedisCacheStore("http://localhost:6379", 300, "t:"));
    }
}
