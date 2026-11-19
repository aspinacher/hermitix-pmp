package com.bb_docs.hermitix.orbit.store;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;

/**
 * 存储连接配置（统一规范 §1.6：MySQL8 + MyBatis；h2/sqlite 仅 test scope）。
 *
 * <p>orbit 与 seed/load 的差异：数据源由 {@code data/Database}（HikariCP）持有并**同时**服务
 * MyBatis mapper 与过渡期事务桥（{@code data/DataAccess}，41 册 §3.2-3），故这里只承载参数。</p>
 *
 * @param jdbcUrl     JDBC URL；生产为 {@code jdbc:mysql://host:3306/hermitix_orbit}
 * @param username    用户名（可空串）
 * @param password    密码（可空串）
 * @param maxPoolSize HikariCP 最大连接数；按内存保守配置（规范 §5）
 *
 * @author aspinacher
 * @since 2026-11-18
 */
public record StoreConfig(String jdbcUrl, String username, String password, int maxPoolSize) {

    private static final int DEFAULT_POOL_SIZE = 10;

    public StoreConfig {
        if (jdbcUrl == null || jdbcUrl.isBlank()) {
            throw new IllegalArgumentException("存储 jdbcUrl 不能为空");
        }
        if (maxPoolSize <= 0) {
            maxPoolSize = DEFAULT_POOL_SIZE;
        }
    }

    /** 常用便捷构造（默认池大小）。 */
    public static StoreConfig of(String jdbcUrl, String username, String password) {
        return new StoreConfig(jdbcUrl, username, password, DEFAULT_POOL_SIZE);
    }

    /** 从平台配置装配（DB_URL / DB_USERNAME / DB_PASSWORD / DB_POOL_SIZE）。 */
    public static StoreConfig from(PlatformConfig config) {
        return new StoreConfig(config.databaseUrl,
                config.databaseUser == null ? "" : config.databaseUser,
                config.databasePassword == null ? "" : config.databasePassword,
                config.poolSize);
    }
}
