package com.bb_docs.hermitix.mock.server.tools;

import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Redis 句柄（一个 host:port 一个实例，由 {@link RedisTools} 提供）：
 * 字符串读写 / 自增 / 过期 / Hash / 键列举。
 *
 * <p>每次调用从池借还连接（try-with-resources），**不跨请求持有连接**——
 * 脚本在业务池并发执行，长持有连接会耗尽池。
 */
public final class RedisAt {

    private final JedisPool pool;

    RedisAt(JedisPool pool) {
        this.pool = pool;
    }

    // ===== 字符串 =====

    /** 取值；不存在返回 null。 */
    public String get(String key) {
        try (Jedis j = pool.getResource()) {
            return j.get(key);
        }
    }

    /** 置值（无过期）。 */
    public String set(String key, String value) {
        try (Jedis j = pool.getResource()) {
            return j.set(key, value);
        }
    }

    /** 置值并设过期（秒）。 */
    public String setex(String key, long seconds, String value) {
        try (Jedis j = pool.getResource()) {
            return j.setex(key, seconds, value);
        }
    }

    /** 仅当键不存在时置值；成功返回 "OK"，已存在返回 null（**幂等键**常用）。 */
    public String setnx(String key, String value) {
        try (Jedis j = pool.getResource()) {
            long r = j.setnx(key, value);
            return r == 1L ? "OK" : null;
        }
    }

    /** 删除，返回删除数。 */
    public long del(String key) {
        try (Jedis j = pool.getResource()) {
            return j.del(key);
        }
    }

    /** 是否存在。 */
    public boolean exists(String key) {
        try (Jedis j = pool.getResource()) {
            return j.exists(key);
        }
    }

    /** 设置过期（秒）。 */
    public long expire(String key, long seconds) {
        try (Jedis j = pool.getResource()) {
            return j.expire(key, seconds);
        }
    }

    /** 剩余生存秒数（-1 无过期 / -2 不存在）。 */
    public long ttl(String key) {
        try (Jedis j = pool.getResource()) {
            return j.ttl(key);
        }
    }

    /** 自增 1，返回自增后的值（键不存在时从 0 起算）。 */
    public long incr(String key) {
        try (Jedis j = pool.getResource()) {
            return j.incr(key);
        }
    }

    /** 自增 delta。 */
    public long incrBy(String key, long delta) {
        try (Jedis j = pool.getResource()) {
            return j.incrBy(key, delta);
        }
    }

    // ===== Hash =====

    /** Hash 置字段。 */
    public long hset(String key, String field, String value) {
        try (Jedis j = pool.getResource()) {
            return j.hset(key, field, value);
        }
    }

    /** Hash 取字段；不存在返回 null。 */
    public String hget(String key, String field) {
        try (Jedis j = pool.getResource()) {
            return j.hget(key, field);
        }
    }

    /** Hash 取全部字段（保持插入顺序不保证——Redis Hash 无序）。 */
    public Map<String, String> hgetAll(String key) {
        try (Jedis j = pool.getResource()) {
            return new LinkedHashMap<>(j.hgetAll(key));
        }
    }

    /** Hash 删字段。 */
    public long hdel(String key, String... fields) {
        try (Jedis j = pool.getResource()) {
            return j.hdel(key, fields);
        }
    }

    // ===== 键 =====

    /** 按模式列举键（{@code user:*}）；**生产慎用**（KEYS 阻塞）——联调定位用。 */
    public Set<String> keys(String pattern) {
        try (Jedis j = pool.getResource()) {
            return j.keys(pattern);
        }
    }

    /** 连通性探测。 */
    public boolean ping() {
        try (Jedis j = pool.getResource()) {
            return "PONG".equalsIgnoreCase(j.ping());
        } catch (Exception e) {
            return false;
        }
    }
}
