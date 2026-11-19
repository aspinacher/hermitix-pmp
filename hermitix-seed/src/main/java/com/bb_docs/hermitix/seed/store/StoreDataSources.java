package com.bb_docs.hermitix.seed.store;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/**
 * HikariCP 数据源工厂（统一规范 §1.6/§5）。池参数按内存保守配置：
 * 不随调用方线程数放大，虚拟线程批量落库时由池本身限流。
 */
public final class StoreDataSources {

    private StoreDataSources() {
    }

    public static HikariDataSource create(StoreConfig cfg) {
        HikariConfig hc = new HikariConfig();
        hc.setJdbcUrl(cfg.jdbcUrl());
        hc.setUsername(cfg.username());
        hc.setPassword(cfg.password());
        hc.setMaximumPoolSize(cfg.maxPoolSize());
        hc.setMinimumIdle(1);
        hc.setPoolName("hermitix-seed-store");
        hc.setAutoCommit(false);
        return new HikariDataSource(hc);
    }
}
