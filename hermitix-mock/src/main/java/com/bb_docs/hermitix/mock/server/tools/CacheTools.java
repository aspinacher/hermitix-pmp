package com.bb_docs.hermitix.mock.server.tools;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 组级缓存工具（脚本 {@code request.tools.cache}）：带 TTL 的键值 + 原子计数器。
 *
 * <p>与 {@code request.session}（M04）的分工：session 语义是**会话态**（登录态、OTP），
 * 由引擎按配置 TTL 统一管理；cache 语义是**业务缓存**（幂等键、限流计数、临时派生值），
 * **键级 TTL 由脚本自己定**，并有 {@link #incr} 这类原子操作。
 *
 * <p>生命周期与**交易组**绑定（组重建/卸载即清空）——与 session 一致，不跨组泄漏。
 * 用 {@link ConcurrentHashMap} + 惰性过期（读时判定，不设清理线程：联调态数据，
 * 残留随组卸载一并消失）。
 */
public final class CacheTools {

    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();

    private static final class Entry {
        final Object value;
        final long expireAtMillis;   // 0 = 永不过期

        Entry(Object value, long expireAtMillis) {
            this.value = value;
            this.expireAtMillis = expireAtMillis;
        }
    }

    public CacheTools() {
    }

    /** 写入并指定 TTL（秒；&lt;=0 = 永不过期）。 */
    public void put(String key, Object value, long ttlSeconds) {
        entries.put(key, new Entry(value, ttlSeconds > 0 ? System.currentTimeMillis() + ttlSeconds * 1000 : 0L));
    }

    /** 写入（永不过期）。 */
    public void put(String key, Object value) {
        put(key, value, 0);
    }

    /** 读取；不存在或已过期返回 null（过期键惰性删除）。 */
    public Object get(String key) {
        Entry e = entries.get(key);
        if (e == null) {
            return null;
        }
        if (isExpired(e)) {
            entries.remove(key, e);
            return null;
        }
        return e.value;
    }

    /** 读取字符串形态（非字符串值按 {@code String.valueOf}）。 */
    public String getString(String key) {
        Object v = get(key);
        return v == null ? null : String.valueOf(v);
    }

    /** 读取带默认值。 */
    public Object get(String key, Object defaultValue) {
        Object v = get(key);
        return v != null ? v : defaultValue;
    }

    /** 是否存在且未过期。 */
    public boolean has(String key) {
        return get(key) != null;
    }

    /** 删除，返回是否删掉了东西。 */
    public boolean remove(String key) {
        Entry e = entries.remove(key);
        if (e == null) {
            return false;
        }
        if (isExpired(e)) {
            return false;
        }
        return true;
    }

    /** 清空（组重建时随实例丢弃；此方法供显式清理）。 */
    public void clear() {
        entries.clear();
    }

    /** 当前条目数（观测用）。 */
    public int size() {
        return entries.size();
    }

    /**
     * 原子自增（缺省 1），返回自增后的值；键不存在或已过期时从 0 起算。
     *
     * <p>典型用途：限流计数（{@code if (cache.incr("qps:card", 1) > 100) ...}）、
     * 幂等序号。**注意**：TTL 在**首次创建**时按 {@code ttlSeconds} 设定，
     * 后续 incr 不刷新 TTL（固定窗口语义，不是滑动窗口）。
     */
    public long incr(String key, long delta, long ttlSeconds) {
        while (true) {
            Entry cur = entries.get(key);
            if (cur != null && isExpired(cur)) {
                entries.remove(key, cur);
                cur = null;
            }
            long base = 0;
            if (cur != null) {
                if (cur.value instanceof Number n) {
                    base = n.longValue();
                } else if (cur.value != null) {
                    try {
                        base = Long.parseLong(String.valueOf(cur.value).trim());
                    } catch (NumberFormatException ignored) {
                        base = 0;
                    }
                }
            }
            long next = base + delta;
            Entry fresh = new Entry(next, cur != null ? cur.expireAtMillis
                : (ttlSeconds > 0 ? System.currentTimeMillis() + ttlSeconds * 1000 : 0L));
            if (cur == null ? entries.putIfAbsent(key, fresh) == null : entries.replace(key, cur, fresh)) {
                return next;
            }
            // CAS 失败：并发下被别人改过，重试
        }
    }

    /** 原子自增（缺省步长 1、不过期）。 */
    public long incr(String key) {
        return incr(key, 1, 0);
    }

    /** 原子自增（指定步长、不过期）。 */
    public long incr(String key, long delta) {
        return incr(key, delta, 0);
    }

    /** 设置 TTL（键不存在或已过期则无事发生）。 */
    public boolean expire(String key, long ttlSeconds) {
        Entry cur = entries.get(key);
        if (cur == null || isExpired(cur)) {
            return false;
        }
        entries.put(key, new Entry(cur.value, System.currentTimeMillis() + ttlSeconds * 1000));
        return true;
    }

    /** 返回当前全部未过期键值（排障/断点观察用）。 */
    public Map<String, Object> snapshot() {
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, Entry> e : entries.entrySet()) {
            if (!isExpired(e.getValue())) {
                out.put(e.getKey(), e.getValue().value);
            }
        }
        return out;
    }

    private boolean isExpired(Entry e) {
        return e.expireAtMillis > 0 && System.currentTimeMillis() >= e.expireAtMillis;
    }
}
