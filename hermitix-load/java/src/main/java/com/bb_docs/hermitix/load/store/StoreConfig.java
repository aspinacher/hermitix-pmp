package com.bb_docs.hermitix.load.store;

/**
 * 存储连接配置（统一规范 §1.6：MySQL8 + MyBatis；h2/sqlite 仅 test scope）。
 *
 * @param jdbcUrl     JDBC URL；生产为 {@code jdbc:mysql://host:3306/hermitix_load}
 * @param username    用户名
 * @param password    密码
 * @param maxPoolSize HikariCP 最大连接数；按内存保守配置（规范 §5），非正数时取默认 4
 */
public record StoreConfig(String jdbcUrl, String username, String password, int maxPoolSize) {

    private static final int DEFAULT_POOL_SIZE = 4;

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
}
