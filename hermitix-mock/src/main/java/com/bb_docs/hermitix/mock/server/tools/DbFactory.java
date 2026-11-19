package com.bb_docs.hermitix.mock.server.tools;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 数据库连接池工厂（脚本 {@code request.tools.db}）：按 JDBC URL 惰性建池并缓存。
 *
 * <p>Groovy 用法：{@code def db = request.tools.db("jdbc:h2:mem:demo")}（实现了
 * {@link #call}，故可直接以 {@code ()} 调用）。拿到 {@link Db} 句柄后
 * {@code db.query(...)} / {@code db.update(...)}。
 *
 * <p><b>驱动两方面</b>：
 * <ul>
 *   <li>**H2 已随平台打包**（含内存库）——{@code jdbc:h2:mem:xxx} 开箱即用，
 *       用来"无外部依赖地模拟下游库"（银行挡板高频场景）</li>
 *   <li>其它驱动（MySQL/PG/Oracle…）放进**交易组的 {@code lib/*.jar}**（既有组私有
 *       类加载机制），用 {@link #at(String, String)} 显式给驱动类名——平台不打包
 *       这些驱动（版本/许可随环境而异）。驱动实例经 **DriverShim** 注册进
 *       {@link DriverManager}：HikariCP 走 DriverManager 取连接，而 DriverManager 会校验
 *       "调用方类加载器能否看见该驱动"——组类加载器在应用加载器之下，直接注册会被判不可见，
 *       故用应用侧的 shim 代理（每个 URL+驱动只注册一次，池缓存保证）</li>
 * </ul>
 *
 * <p>池参数保守（**单实例联调**定位）：最大 4 连接、30s 获取超时。
 * 组重建/卸载时由 {@code ScriptTools.close()} 统一关闭，避免连接泄漏。
 */
public final class DbFactory implements AutoCloseable {

    /** 组私有类加载器——用于加载放在组 lib/ 里的 JDBC 驱动。 */
    private final ClassLoader driverLoader;
    private final ConcurrentHashMap<String, HikariDataSource> pools = new ConcurrentHashMap<>();

    public DbFactory(ClassLoader driverLoader) {
        this.driverLoader = driverLoader;
    }

    /** Groovy 便捷语法：{@code tools.db("jdbc:h2:mem:x")}。 */
    public Db call(String jdbcUrl) {
        return at(jdbcUrl);
    }

    /** 按 URL 取句柄（驱动由 DriverManager 自动发现——H2 走这条路）。 */
    public Db at(String jdbcUrl) {
        return at(jdbcUrl, null);
    }

    /** 按 URL + 驱动类名取句柄（驱动放组 lib/ 时用；驱动用**组类加载器**装载）。 */
    public Db at(String jdbcUrl, String driverClassName) {
        if (jdbcUrl == null || jdbcUrl.isBlank()) {
            throw new IllegalArgumentException("JDBC URL 不能为空");
        }
        String key = jdbcUrl + "|" + (driverClassName == null ? "" : driverClassName);
        HikariDataSource pool = pools.computeIfAbsent(key, k -> buildPool(jdbcUrl, driverClassName));
        return new Db(pool);
    }

    /** 已建池数（观测用）。 */
    public int poolCount() {
        return pools.size();
    }

    private HikariDataSource buildPool(String jdbcUrl, String driverClassName) {
        HikariConfig cfg = new HikariConfig();
        if (driverClassName != null && !driverClassName.isBlank()) {
            registerFromGroupLoader(driverClassName);
            cfg.setDriverClassName(driverClassName);
        }
        cfg.setJdbcUrl(jdbcUrl);
        cfg.setMaximumPoolSize(4);
        cfg.setMinimumIdle(1);
        cfg.setConnectionTimeout(30_000);
        cfg.setIdleTimeout(60_000);
        cfg.setMaxLifetime(600_000);
        cfg.setPoolName("hermitix-" + Integer.toHexString(jdbcUrl.hashCode()));
        return new HikariDataSource(cfg);
    }

    /** 用组类加载器装载驱动，并以应用侧 shim 注册（原因见类注释）。 */
    private void registerFromGroupLoader(String driverClassName) {
        try {
            Class<?> clazz = Class.forName(driverClassName, true, driverLoader);
            Driver driver = (Driver) clazz.getDeclaredConstructor().newInstance();
            DriverManager.registerDriver(new DriverShim(driver));
        } catch (Exception e) {
            throw new IllegalStateException("加载 JDBC 驱动失败 " + driverClassName
                + "（请确认驱动 jar 已放入交易组 lib/）: " + e.getMessage(), e);
        }
    }

    @Override
    public void close() {
        for (HikariDataSource p : pools.values()) {
            try {
                p.close();
            } catch (Exception ignored) {
                // 关闭失败不影响其余池的释放
            }
        }
        pools.clear();
    }

    /** 驱动代理：把组类加载器里的驱动"挂到"应用类加载器名下（DriverManager 可见性校验）。 */
    private static final class DriverShim implements Driver {
        private final Driver delegate;

        DriverShim(Driver delegate) {
            this.delegate = delegate;
        }

        @Override
        public java.sql.Connection connect(String url, Properties info) throws SQLException {
            return delegate.connect(url, info);
        }

        @Override
        public boolean acceptsURL(String url) throws SQLException {
            return delegate.acceptsURL(url);
        }

        @Override
        public java.sql.DriverPropertyInfo[] getPropertyInfo(String url, Properties info) throws SQLException {
            return delegate.getPropertyInfo(url, info);
        }

        @Override
        public int getMajorVersion() {
            return delegate.getMajorVersion();
        }

        @Override
        public int getMinorVersion() {
            return delegate.getMinorVersion();
        }

        @Override
        public boolean jdbcCompliant() {
            return delegate.jdbcCompliant();
        }

        @Override
        public java.util.logging.Logger getParentLogger() {
            return java.util.logging.Logger.getGlobal();
        }
    }
}
