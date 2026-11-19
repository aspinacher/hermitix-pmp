package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.contract.SessionStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 组级会话存储实现（{@link SessionStore}）：实例挂在 {@link Group} 上，随组生命周期存在——
 * 组热加载（重建新 {@link Group}）/ 卸载（{@code pruneMissingGroups}）即整体丢弃，无跨次泄漏。
 *
 * <p>设计要点：
 * <ul>
 *   <li>并发安全：{@link ConcurrentHashMap}；脚本在业务池并发执行，读写无需外部分锁</li>
 *   <li>过期：**滑动 TTL**（写入刷新倒计时）+ **惰性删除**（读时判定，不设清理线程）——
 *       会话是联调态数据，惰性删除的少量残留随组卸载一并消失，不值得加一个节拍</li>
 *   <li>容量上限：防「脚本把 session 当堆场」涨爆内存；超限拒写新键（同键更新不受限）、
 *       **一次性告警**（不刷屏）</li>
 * </ul>
 */
public final class GroupSessionStore implements SessionStore {

    private static final Logger log = LoggerFactory.getLogger(GroupSessionStore.class);

    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    /** 过期时长（毫秒）；<=0 = 不过期。 */
    private final long ttlMillis;
    private final int maxEntries;
    /** 容量告警只发一次（签名式，防每请求刷屏）。 */
    private volatile boolean capacityWarned = false;

    private static final class Entry {
        final Object value;
        final long expireAtMillis;   // 0 = 永不过期

        Entry(Object value, long expireAtMillis) {
            this.value = value;
            this.expireAtMillis = expireAtMillis;
        }
    }

    /** @param ttlSeconds 过期秒数（<=0 = 不过期）；@param maxEntries 条目上限（最小 1）。 */
    public GroupSessionStore(long ttlSeconds, int maxEntries) {
        this.ttlMillis = ttlSeconds > 0 ? TimeUnit.SECONDS.toMillis(ttlSeconds) : 0L;
        this.maxEntries = Math.max(1, maxEntries);
    }

    /** 测试专用：毫秒级 TTL（短过期路径不必 sleep 整秒）。 */
    GroupSessionStore(long ttlMillis, int maxEntries, boolean millisTtl) {
        this.ttlMillis = millisTtl && ttlMillis > 0 ? ttlMillis : 0L;
        this.maxEntries = Math.max(1, maxEntries);
    }

    @Override
    public boolean put(String key, Object value) {
        if (key == null) {
            return false;
        }
        long expireAt = expiryOf() > 0 ? System.currentTimeMillis() + expiryOf() : 0L;
        Entry fresh = new Entry(value, expireAt);
        Entry prev = entries.put(key, fresh);
        if (prev != null) {
            return true;   // 同键更新：不受容量限制（刷新自己的会话不该被拒）
        }
        if (entries.size() > maxEntries) {
            // 双参 remove：只撤自己刚放进去的——若并发下已被别的线程覆盖，撤失败也不误删他人新值
            if (entries.remove(key, fresh) && !capacityWarned) {
                capacityWarned = true;
                log.warn("会话存储已达容量上限 {}，拒绝写入新键（会话过多或 TTL 过长；既有键不受影响）", maxEntries);
            }
            return false;
        }
        return true;
    }

    @Override
    public Object get(String key) {
        if (key == null) {
            return null;   // CHM 不容 null 键；与 put(null) 的「拒写」语义对称，null 键即不存在
        }
        Entry e = entries.get(key);
        if (e == null) {
            return null;
        }
        if (isExpired(e)) {
            entries.remove(key, e);   // 惰性删除：双参防误删并发覆盖后的新条目
            return null;
        }
        return e.value;
    }

    @Override
    public Object get(String key, Object defaultValue) {
        Object v = get(key);
        return v != null ? v : defaultValue;
    }

    @Override
    public boolean has(String key) {
        return get(key) != null;
    }

    @Override
    public void remove(String key) {
        if (key != null) {
            entries.remove(key);
        }
    }

    /** 组卸载/重建时清空（{@link Group#close} 调用；不调也随实例 GC，显式清语义更明确）。 */
    public void clear() {
        entries.clear();
    }

    private boolean isExpired(Entry e) {
        return e.expireAtMillis > 0 && System.currentTimeMillis() >= e.expireAtMillis;
    }

    /** 当前 TTL（毫秒，<=0 = 不过期）；测试与观测用。 */
    long expiryOf() {
        return ttlMillis;
    }

    /** 当前条目数（观测/测试用）。 */
    int size() {
        return entries.size();
    }
}
