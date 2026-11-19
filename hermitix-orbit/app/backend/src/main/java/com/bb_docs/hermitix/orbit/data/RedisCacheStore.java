package com.bb_docs.hermitix.orbit.data;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisClientConfig;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import java.net.URI;

/**
 * Redis 缓存：Jedis 裸用（不引 spring-data-redis）。**多实例共享**，失效能跨实例同步。
 *
 * <p>连接串形如 {@code redis://[:password@]host:port[/db]}（TLS 用 {@code rediss://}），
 * 由 {@code REDIS_URL} 配置。键统一加前缀（见 {@code CACHE_KEY_PREFIX}）避免与他人共用实例时冲突。</p>
 *
 * <p><b>降级是运行期的</b>：任何一次操作失败（网络抖动 / 实例重启）都只**记一条警告并按未命中处理**，
 * 绝不把异常抛给请求线程——缓存是优化不是依赖，Redis 挂了平台照常工作（退化为「每次都回源」）。</p>
 *
 * @author aspinacher
 * @since 2026-10-08
 */
public class RedisCacheStore implements CacheStore {

    private static final Logger log = LoggerFactory.getLogger(RedisCacheStore.class);

    /** 记警告的节流间隔：Redis 长时间不可用时不要刷日志 */
    private static final long WARN_INTERVAL_MS = 30_000;

    private final JedisPool pool;
    private final String prefix;
    private volatile long lastWarnAt;

    /**
     * @param url        Redis 连接串
     * @param timeoutMs  连接 / 读写超时（毫秒）
     * @param keyPrefix  缓存键统一前缀（如 `hermitix-orbit:`）
     */
    public RedisCacheStore(String url, int timeoutMs, String keyPrefix) {
        URI uri = URI.create(url.trim());
        String scheme = uri.getScheme() == null ? "redis" : uri.getScheme().toLowerCase();
        if (!"redis".equals(scheme) && !"rediss".equals(scheme)) {
            throw new IllegalArgumentException("REDIS_URL 只支持 redis:// 或 rediss:// 前缀：" + url);
        }
        String host = uri.getHost() == null ? "localhost" : uri.getHost();
        int port = uri.getPort() > 0 ? uri.getPort() : 6379;
        String password = passwordOf(uri);
        int database = databaseOf(uri);

        JedisPoolConfig poolConfig = new JedisPoolConfig();
        JedisClientConfig clientConfig = DefaultJedisClientConfig.builder()
                .password(password)
                .database(database)
                .ssl("rediss".equals(scheme))
                .connectionTimeoutMillis(timeoutMs)
                .socketTimeoutMillis(timeoutMs)
                .build();
        this.pool = new JedisPool(poolConfig, new HostAndPort(host, port), clientConfig);
        this.prefix = keyPrefix == null ? "" : keyPrefix;
    }

    /**
     * 探活：工厂用它决定是否采用 Redis 后端（连不上就降级）。
     *
     * @return 连通返回 true；否则 false（不抛异常）
     */
    public boolean ping() {
        try (Jedis jedis = pool.getResource()) {
            return "PONG".equalsIgnoreCase(jedis.ping());
        } catch (Exception ex) {
            log.warn("Redis 探活失败：{}", ex.getMessage());
            return false;
        }
    }

    @Override
    public String get(String key) {
        try (Jedis jedis = pool.getResource()) {
            return jedis.get(prefix + key);
        } catch (Exception ex) {
            warnDegraded("读", ex);
            return null;
        }
    }

    @Override
    public void put(String key, String value, long ttlSeconds) {
        try (Jedis jedis = pool.getResource()) {
            if (ttlSeconds > 0) {
                jedis.setex(prefix + key, ttlSeconds, value);
            } else {
                jedis.set(prefix + key, value);
            }
        } catch (Exception ex) {
            warnDegraded("写", ex);
        }
    }

    @Override
    public void evict(String key) {
        try (Jedis jedis = pool.getResource()) {
            jedis.del(prefix + key);
        } catch (Exception ex) {
            warnDegraded("失效", ex);
        }
    }

    @Override
    public String backend() {
        return "redis";
    }

    @Override
    public boolean shared() {
        return true;
    }

    /** 关闭连接池（进程退出时调用）。 */
    public void close() {
        pool.close();
    }

    /** 记一条降级警告；同一窗口内只记一次，避免 Redis 不可用时刷屏。 */
    private void warnDegraded(String action, Exception ex) {
        long now = System.currentTimeMillis();
        if (now - lastWarnAt >= WARN_INTERVAL_MS) {
            lastWarnAt = now;
            log.warn("Redis 缓存{}失败，本次按未命中处理（降级为回源）：{}", action, ex.getMessage());
        }
    }

    /** 从 userinfo 取口令：支持 `:password@` 与 `user:password@` 两种写法。 */
    private static String passwordOf(URI uri) {
        String userInfo = uri.getUserInfo();
        if (userInfo == null || userInfo.isEmpty()) {
            return null;
        }
        int colon = userInfo.indexOf(':');
        return colon < 0 ? userInfo : userInfo.substring(colon + 1);
    }

    /** 从路径取库号：`/0`、`/1` …… 缺省 0。 */
    private static int databaseOf(URI uri) {
        String path = uri.getPath();
        if (path == null || path.length() <= 1) {
            return 0;
        }
        try {
            return Integer.parseInt(path.substring(1));
        } catch (NumberFormatException ex) {
            return 0;
        }
    }
}
