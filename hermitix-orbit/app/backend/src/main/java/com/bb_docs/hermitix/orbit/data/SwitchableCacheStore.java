package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.config.SysConfigOverrides;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * **可运行期切换**的缓存：把后端选择（进程内 / Redis）收在一个薄委托里，
 * 「基础配置 » 存储与缓存」改了开关或地址后调 {@link #reload()} 就地重建——**不必重启**。
 *
 * <p>代价：每次操作多一层方法调用（可忽略）。线程安全：`current` 用 volatile，切换时旧连接池被关闭，
 * 在途请求可能命中旧实例一次（缓存本就允许降级）——无一致性风险。</p>
 *
 * @author aspinacher
 * @since 2026-10-15
 */
public final class SwitchableCacheStore implements CacheStore, Reloadable {

    private static final Logger log = LoggerFactory.getLogger(SwitchableCacheStore.class);

    private final PlatformConfig config;
    private final SystemConfigStore store;
    private volatile CacheStore current;

    public SwitchableCacheStore(PlatformConfig config, SystemConfigStore store) {
        this.config = config;
        this.store = store;
        reload();
    }

    @Override
    public synchronized void reload() {
        SysConfigOverrides.apply(config, store);          // 「基础配置」里已配置的值覆盖环境变量
        CacheStore next = CacheStores.create(config);      // Redis 不可用会自动降级为进程内
        CacheStore previous = current;
        current = next;
        if (previous instanceof RedisCacheStore redis) {
            try {
                redis.close();
            } catch (Exception ignored) {
                // 关旧连接池失败无所谓
            }
        }
        log.info("缓存后端已应用：{}（跨实例共享={}）", next.backend(), next.shared());
    }

    @Override
    public String get(String key) {
        return current.get(key);
    }

    @Override
    public void put(String key, String value, long ttlSeconds) {
        current.put(key, value, ttlSeconds);
    }

    @Override
    public void evict(String key) {
        current.evict(key);
    }

    @Override
    public String backend() {
        return current.backend();
    }

    @Override
    public boolean shared() {
        return current.shared();
    }
}
