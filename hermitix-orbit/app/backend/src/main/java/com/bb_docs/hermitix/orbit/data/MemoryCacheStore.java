package com.bb_docs.hermitix.orbit.data;

import java.util.concurrent.ConcurrentHashMap;

/**
 * 进程内缓存：过期时间由**惰性删除**维护（读时判过期）+ 写入时**顺带清理**，不起后台线程。
 *
 * <p>默认后端（未配 Redis 或 Redis 不可用时），也是「降级」的落点。单实例足够；
 * 多实例下失效不跨进程，靠 TTL 兜底（见 {@link CacheStore}）。</p>
 *
 * @author aspinacher
 * @since 2026-10-08
 */
public class MemoryCacheStore implements CacheStore {

    /** 条目数上限：超过就顺手清一遍过期项，避免长期无失效的场景把内存撑大 */
    private static final int CLEANUP_THRESHOLD = 10_000;

    /** 值 + 绝对过期时刻（{@code 0} 表示永不过期） */
    private record Entry(String value, long expireAt) {
        boolean expired(long now) {
            return expireAt > 0 && now >= expireAt;
        }
    }

    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();

    @Override
    public String get(String key) {
        Entry entry = entries.get(key);
        if (entry == null) {
            return null;
        }
        if (entry.expired(System.currentTimeMillis())) {
            entries.remove(key, entry);   // 惰性删除：只在有人读到时清
            return null;
        }
        return entry.value();
    }

    @Override
    public void put(String key, String value, long ttlSeconds) {
        long expireAt = ttlSeconds > 0 ? System.currentTimeMillis() + ttlSeconds * 1000L : 0L;
        entries.put(key, new Entry(value, expireAt));
        if (entries.size() > CLEANUP_THRESHOLD) {
            cleanup();
        }
    }

    @Override
    public void evict(String key) {
        entries.remove(key);
    }

    @Override
    public String backend() {
        return "memory";
    }

    /** 清理全部已过期项。 */
    private void cleanup() {
        long now = System.currentTimeMillis();
        entries.entrySet().removeIf(entry -> entry.getValue().expired(now));
    }
}
