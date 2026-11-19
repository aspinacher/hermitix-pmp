package com.bb_docs.hermitix.orbit.data;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Redis 缓存后端的真跑：对着**假 Redis 服务器**（{@link RedisTestServer}）验证探活 / 读写 / TTL 写 /
 * 失效 / 连接串解析，以及**服务不可用时降级**（不抛、按未命中处理）。
 *
 * <p>2026-11-12（TD-1 第十四批）**勘误与增补**：本文件曾被新批次覆盖式改写、丢失原 3 用例
 * （round-trip / URL 变体与坏 scheme / 断连降级），现已**原样恢复**；原用例已盖住断连降级的
 * 基本形态，故只**增补**它没有的两条——死端口上**连续失败**（`warnDegraded` 节流窗口）与
 * URL 库号非数字回落 0。历史教训记 04 日志：覆盖式写入前必须先读既有文件（本次靠
 * git 基线对比发现并恢复，commit 17a5c2a6 为误写现场）。</p>
 *
 * @author aspinacher
 * @since 2026-10-15
 */
class RedisCacheStoreTests {

    @Test
    void roundTripAgainstStub() throws Exception {
        try (RedisTestServer server = new RedisTestServer()) {
            RedisCacheStore cache = new RedisCacheStore(server.url("1"), 2000, "t:");
            assertTrue(cache.ping());
            assertEquals("redis", cache.backend());
            assertTrue(cache.shared());

            assertNull(cache.get("k"));
            cache.put("k", "v", 0);
            assertEquals("v", cache.get("k"));
            cache.put("k2", "v2", 60);           // 带 TTL → SETEX
            assertEquals("v2", cache.get("k2"));
            cache.evict("k");
            assertNull(cache.get("k"));
            cache.close();
        }
    }

    @Test
    void urlVariantsAndBadScheme() throws Exception {
        try (RedisTestServer server = new RedisTestServer()) {
            // 带口令与库号
            RedisCacheStore withAuth = new RedisCacheStore(
                    "redis://user:pass@127.0.0.1:" + server.port() + "/2", 2000, "");
            assertTrue(withAuth.ping());
            withAuth.close();
        }
        // 非法前缀 → 构造即报错
        assertThrows(IllegalArgumentException.class, () -> new RedisCacheStore("http://localhost:1", 100, ""));
    }

    @Test
    void degradesWhenServerDown() throws Exception {
        RedisTestServer server = new RedisTestServer();
        RedisCacheStore cache = new RedisCacheStore(server.url("0"), 300, "");
        assertTrue(cache.ping());
        server.close();
        // 断开后读写降级：不抛异常，读按未命中
        assertNull(cache.get("x"));
        cache.put("x", "y", 0);
        cache.evict("x");
        cache.close();
    }

    // ── 2026-11-12 增补（TD-1 第十四批）：原 3 用例没有的两条 ──────────

    @Test
    void deadPortRepeatedFailuresStayQuietAndNull() {
        // 指向**确定连不上**的死端口：连续多轮 get / put / evict 全部降级——
        // 不抛、读按未命中；`warnDegraded` 的节流窗口内不刷警告（行为上：照常返回）
        RedisCacheStore dead = new RedisCacheStore("redis://127.0.0.1:1", 150, "hermitix-orbit:test:");
        try {
            for (int i = 0; i < 3; i++) {
                assertNull(dead.get("k" + i));
                dead.put("k" + i, "v", 60);
                dead.evict("k" + i);
            }
            assertFalse(dead.ping(), "死端口探活恒 false");
        } finally {
            dead.close();
        }
    }

    @Test
    void nonNumericDatabaseInUrlFallsBackToZero() {
        // URL 路径库号非数字（/abc）⇒ 解析失败回落 0，构造不抛
        RedisCacheStore weird = new RedisCacheStore("redis://127.0.0.1:1/abc", 150, "p:");
        try {
            assertNull(weird.get("k"), "库号兜底后仍是死端口 ⇒ 读失败 → null");
        } finally {
            weird.close();
        }
    }
}
