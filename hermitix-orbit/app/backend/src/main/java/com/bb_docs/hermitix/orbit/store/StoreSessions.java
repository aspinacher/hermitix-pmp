package com.bb_docs.hermitix.orbit.store;

import java.util.Map;
import java.util.WeakHashMap;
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

    /**
     * 按**数据源实例**缓存（弱键）：同一「URL + 用户」重复调用返回同一工厂；
     * 不同 DataSource 实例（同 URL 先后开两个池——测试起停最常见的形态）各拿各的工厂，
     * 不会拿到绑在已关闭池上的旧工厂（缓存若只按 URL 就会，StoreSessions 实测踩过）。
     */
    private static final Map<DataSource, Map<String, SqlSessionFactory>> FACTORIES = new WeakHashMap<>();

    private StoreSessions() {
    }

    public static SqlSessionFactory factory(StoreConfig cfg, DataSource dataSource) {
        String key = cfg.jdbcUrl() + "|" + (cfg.username() == null ? "" : cfg.username());
        synchronized (FACTORIES) {
            return FACTORIES.computeIfAbsent(dataSource, k -> new ConcurrentHashMap<>())
                    .computeIfAbsent(key, k -> build(cfg, dataSource));
        }
    }

    private static SqlSessionFactory build(StoreConfig cfg, DataSource dataSource) {
        Environment env = new Environment("hermitix-orbit-store",
                new JdbcTransactionFactory(), dataSource);
        Configuration configuration = new Configuration(env);
        configuration.setUseGeneratedKeys(true);
        configuration.addMapper(SystemConfigMapper.class);
        configuration.addMapper(ProjectConfigMapper.class);
        configuration.addMapper(MenuConfigMapper.class);
        configuration.addMapper(LayoutMapper.class);
        configuration.addMapper(SysUploadMapper.class);   // 事务桥收敛第一批（41 册 §3.2-3）
        configuration.addMapper(ProjectIterationMapper.class);   // 第二批：项目迭代
        configuration.addMapper(LoginAttemptMapper.class);         // 第二批：登录失败锁定
        configuration.addMapper(MessageMapper.class);              // 第二批：站内消息（未读数）
        configuration.addMapper(MessagePreferenceMapper.class);    // 第二批：通知偏好
        configuration.addMapper(LoginProviderMapper.class);           // 第三批：登录方式配置
        configuration.addMapper(SsoIdentityMapper.class);             // 第三批：SSO 身份绑定
        configuration.addMapper(UserMapper.class);                      // 第四批：用户域
        configuration.addMapper(ProjectRoleMapper.class);           // 第五批：项目角色管理
        configuration.addMapper(ProjectMemberMapper.class);         // 第五批：项目成员
        configuration.addMapper(SystemMapper.class);                  // 第六批：被测系统
        configuration.addMapper(ProjectMapper.class);                 // 第六批：项目
        configuration.addMapper(TotpMapper.class);                      // 第四批：二步验证
        return new SqlSessionFactoryBuilder().build(configuration);
    }
}
