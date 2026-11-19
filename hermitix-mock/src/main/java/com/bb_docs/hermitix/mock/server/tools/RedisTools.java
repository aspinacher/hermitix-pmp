package com.bb_docs.hermitix.mock.server.tools;

import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Redis 客户端工厂（脚本 {@code request.tools.redis}）：按 host:port 惰性建连接池并缓存。
 *
 * <p>Groovy 用法：{@code request.tools.redis.at("127.0.0.1", 6379).set("k", "v")}。
 *
 * <p>用 **Jedis**（最轻的成熟 Redis 客户端，1MB 级）。语义边界：
 * <ul>
 *   <li>平台**不内嵌 Redis 服务端**——本工具是"脚本主动读写真实 Redis"（缓存/限流/幂等），
 *       与"M04 组级会话存储（挡板自己的内存态）"是两回事</li>
 *   <li>连接池上限保守（8），单实例联调定位；组重建/卸载时由 {@code ScriptTools.close()} 关闭</li>
 * </ul>
 */
public final class RedisTools implements AutoCloseable {

    private final ConcurrentHashMap<String, JedisPool> pools = new ConcurrentHashMap<>();

    public RedisTools() {
    }

    /** 缺省本机 6379。 */
    public RedisAt defaultLocal() {
        return at("127.0.0.1", 6379);
    }

    /** 按 host:port 取句柄（连接池惰性创建）。 */
    public RedisAt at(String host, int port) {
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Redis host 不能为空");
        }
        if (port <= 0 || port > 65535) {
            throw new IllegalArgumentException("Redis port 非法: " + port);
        }
        String key = host + ":" + port;
        JedisPool pool = pools.computeIfAbsent(key, k -> buildPool(host, port));
        return new RedisAt(pool);
    }

    /**
     * 带鉴权与库号取句柄（Redis 常配密码 + 指定 db）。
     *
     * @param host     主机
     * @param port     端口
     * @param password 口令（null/空 = 不鉴权）
     * @param database 库号（0~15；<0 = 用服务端默认 db0）
     */
    public RedisAt at(String host, int port, String password, int database) {
        if (password == null || password.isBlank()) {
            return at(host, port, database);
        }
        String key = host + ":" + port + ":" + password + ":" + database;
        JedisPool pool = pools.computeIfAbsent(key, k -> buildPool(host, port, password, database));
        return new RedisAt(pool);
    }

    /** 指定库号取句柄（不鉴权）。 */
    public RedisAt at(String host, int port, int database) {
        String key = host + ":" + port + ":db" + database;
        JedisPool pool = pools.computeIfAbsent(key, k -> buildPool(host, port, null, database));
        return new RedisAt(pool);
    }

    /** 按 {@code "host:port"} 取句柄；不含端口时用 6379。 */
    public RedisAt at(String hostPort) {
        if (hostPort == null || hostPort.isBlank()) {
            return defaultLocal();
        }
        int i = hostPort.lastIndexOf(':');
        if (i < 0) {
            return at(hostPort.trim(), 6379);
        }
        return at(hostPort.substring(0, i).trim(), Integer.parseInt(hostPort.substring(i + 1).trim()));
    }

    /** 已建池数（观测用）。 */
    public int poolCount() {
        return pools.size();
    }

    private static JedisPool buildPool(String host, int port) {
        return buildPool(host, port, null, -1);
    }

    /** 建池（可带口令与库号）。 */
    private static JedisPool buildPool(String host, int port, String password, int database) {
        JedisPoolConfig cfg = new JedisPoolConfig();
        cfg.setMaxTotal(8);
        cfg.setMaxIdle(4);
        cfg.setMinIdle(0);
        cfg.setTestOnBorrow(true);
        String pwd = (password == null || password.isBlank()) ? null : password;
        int db = database >= 0 ? database : 0;
        if (pwd == null) {
            return new JedisPool(cfg, host, port, (int) Duration.ofSeconds(5).toMillis());
        }
        return new JedisPool(cfg, host, port, (int) Duration.ofSeconds(5).toMillis(), pwd, db);
    }

    @Override
    public void close() {
        for (JedisPool p : pools.values()) {
            try {
                p.close();
            } catch (Exception ignored) {
                // 关闭失败不影响其余池
            }
        }
        pools.clear();
    }
}
