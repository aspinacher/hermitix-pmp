package com.bb_docs.hermitix.orbit.store;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/**
 * HikariCP 数据源工厂（统一规范 §1.6/§5）。池参数按内存保守配置：
 * 不随调用方线程数放大，业务并发由池本身限流。
 *
 * <p><b>autoCommit 保持池默认 true</b>（与 seed 不同）：orbit 的数据源同时服务
 * MyBatis mapper 与过渡期原始 JDBC 桥（{@code data/Database} 的 query/execute 走隐式提交）——
 * 池级 autoCommit=false 会让后者全部丢提交。事务语义由 MyBatis 会话级管理
 * （{@code openSession(false)} + 手动 commit/rollback，见各 Store）。</p>
 */
public final class StoreDataSources {

    private StoreDataSources() {
    }

    public static HikariDataSource create(StoreConfig cfg) {
        HikariConfig hc = new HikariConfig();
        hc.setJdbcUrl(cfg.jdbcUrl());
        if (!cfg.username().isEmpty()) {
            hc.setUsername(cfg.username());
        }
        if (!cfg.password().isEmpty()) {
            hc.setPassword(cfg.password());
        }
        hc.setMaximumPoolSize(cfg.maxPoolSize());
        hc.setMinimumIdle(1);
        hc.setPoolName("hermitix-orbit-store");
        return new HikariDataSource(hc);
    }
}
