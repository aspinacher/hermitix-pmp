package com.bb_docs.hermitix.load.store;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.sql.DataSource;

import org.apache.ibatis.mapping.Environment;
import org.apache.ibatis.session.Configuration;
import org.apache.ibatis.session.SqlSessionFactory;
import org.apache.ibatis.session.SqlSessionFactoryBuilder;
import org.apache.ibatis.transaction.jdbc.JdbcTransactionFactory;

/**
 * SqlSessionFactory 全局单例（统一规范 §5：无 Spring 的官方装配路径）。
 * 同一「URL + 用户」只装配一次；mapper 一律 XML（与接口同包同名，
 * {@code addMapper} 会自动加载相邻的 XML）。
 */
public final class StoreSessions {

    private static final Map<String, SqlSessionFactory> FACTORIES = new ConcurrentHashMap<>();

    private StoreSessions() {
    }

    /** 按 JDBC URL + 用户名缓存：同一数据源重复调用返回同一工厂。 */
    public static SqlSessionFactory factory(StoreConfig cfg, DataSource dataSource) {
        String key = cfg.jdbcUrl() + "|" + (cfg.username() == null ? "" : cfg.username());
        return FACTORIES.computeIfAbsent(key, k -> build(cfg, dataSource));
    }

    private static SqlSessionFactory build(StoreConfig cfg, DataSource dataSource) {
        Environment env = new Environment("hermitix-load-store",
                new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(env);
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.setUseGeneratedKeys(true);
        configuration.addMapper(RunRecordMapper.class);
        return new SqlSessionFactoryBuilder().build(configuration);
    }
}
