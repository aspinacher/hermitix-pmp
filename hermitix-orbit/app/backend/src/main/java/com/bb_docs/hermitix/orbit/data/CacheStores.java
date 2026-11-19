package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 缓存后端的选择：配了 {@code REDIS_URL} 且**连通**用 Redis（多实例共享）；否则退化为进程内缓存。
 *
 * <p>降级有**两处**：</p>
 * <ol>
 *   <li><b>启动时</b>——这里：Redis URL 缺失或探活失败，改用 {@link MemoryCacheStore}（只记一条警告，不拦启动）；</li>
 *   <li><b>运行期</b>——{@link RedisCacheStore} 内部：单次操作失败按未命中处理，不抛异常。</li>
 * </ol>
 *
 * <p>因此「Redis 是优化不是依赖」在代码里成立：没有 Redis 的平台功能完整，只是少了跨实例的缓存与失效同步。</p>
 *
 * @author aspinacher
 * @since 2026-10-08
 */
public final class CacheStores {

    private static final Logger log = LoggerFactory.getLogger(CacheStores.class);

    private CacheStores() {
    }

    /** 按配置创建缓存；Redis 不可用时降级为进程内缓存。 */
    public static CacheStore create(PlatformConfig config) {
        String url = config.redisUrl == null ? "" : config.redisUrl.trim();
        if (!url.isEmpty()) {
            RedisCacheStore redis = null;
            try {
                redis = new RedisCacheStore(url, config.redisTimeoutMs, config.cacheKeyPrefix);
                if (redis.ping()) {
                    log.info("缓存后端：Redis（{}，键前缀 {}）", url, config.cacheKeyPrefix);
                    return redis;
                }
            } catch (Exception ex) {
                log.warn("Redis 缓存初始化失败，降级为进程内缓存：{}", ex.getMessage());
            }
            if (redis != null) {
                redis.close();   // 探活失败，连接池没用了，关掉免得泄漏
            }
        }
        log.info("缓存后端：进程内（未配置 REDIS_URL，或 Redis 不可用）");
        return new MemoryCacheStore();
    }
}
