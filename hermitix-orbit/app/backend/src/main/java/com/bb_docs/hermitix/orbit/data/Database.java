package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.store.StoreConfig;
import com.bb_docs.hermitix.orbit.store.StoreSessions;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.io.Closeable;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.apache.ibatis.session.SqlSessionFactory;

/**
 * 数据访问：HikariCP 连接池 + 查询/执行/事务。
 *
 * <p>用**参数化 SQL**（`query`/`queryOne`/`count`/`execute`/`transaction`）；结果统一
 * `List&lt;Map&gt;` / `Map`（列名按 SQL 别名）。</p>
 *
 * <p>原来是 Groovy 闭包的地方（`transaction`/`withConnection`）改成**函数式接口**：
 * 业务侧（Java 或仍为 Groovy 的脚本）用 lambda / 闭包即可，Groovy 闭包会自动协变为接口。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class Database implements Closeable {

    /** 借到连接后的回调（`throws Exception` 以便内部直接跑 JDBC）。 */
    @FunctionalInterface
    public interface ConnectionCallback<T> {
        T apply(Connection conn) throws Exception;
    }

    /** 预处理语句回调。 */
    @FunctionalInterface
    public interface StatementCallback<T> {
        T apply(PreparedStatement ps) throws Exception;
    }

    private final PlatformConfig config;

    private final HikariDataSource dataSource;

    /** store 层 SqlSessionFactory（懒建；与连接池同源，见 store/StoreSessions，规范 §5）。 */
    private volatile SqlSessionFactory storeFactory;

    public Database(PlatformConfig config) {
        this.config = config;
        String url = config.databaseUrl;
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("""
                    未配置数据库连接（环境变量 DB_URL）。P2 数据层迁移后平台不再内嵌库，必须显式配置。示例：
                      生产   jdbc:mysql://localhost:3306/hermitix_orbit?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai
                      测试   jdbc:h2:file:./var/data/hermitix-orbit;MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE""");
        }
        if (url.startsWith("jdbc:sqlite")) {
            throw new IllegalStateException(
                    "SQLite 已随 P2 数据层迁移移除（统一规范 §1#6：h2/sqlite 仅 test scope）——"
                            + "请改配 MySQL（DB_URL=jdbc:mysql://…，schema 钦定 hermitix_orbit）。");
        }
        HikariConfig hikari = new HikariConfig();
        hikari.setJdbcUrl(url);
        if (config.databaseUser != null && !config.databaseUser.isEmpty()) {
            hikari.setUsername(config.databaseUser);
        }
        if (config.databasePassword != null && !config.databasePassword.isEmpty()) {
            hikari.setPassword(config.databasePassword);
        }
        hikari.setMaximumPoolSize(config.poolSize);
        // 池参数按内存保守配置（规范 §5）：最小空闲连接 1，不为「可能的最大并发」常备连接
        hikari.setMinimumIdle(1);
        hikari.setPoolName("hermitix-orbit");
        this.dataSource = new HikariDataSource(hikari);
    }

    /** 池数据源（Flyway 迁移与 store 会话工厂共用同一条池）。 */
    public HikariDataSource dataSource() {
        return dataSource;
    }

    /** 连接串（分轨判定用：jdbc:mysql → Flyway 真轨；jdbc:h2 → 脚本执行测试轨）。 */
    public String jdbcUrl() {
        return config.databaseUrl;
    }

    /** 平台配置（方言等；插件 schema 落库的分轨与兼容期回退要用）。 */
    public PlatformConfig config() {
        return config;
    }

    /** store 层 SqlSessionFactory（懒建单例；mapper XML 见 store/ 包，41 册 §3.2-3）。 */
    public SqlSessionFactory storeFactory() {
        SqlSessionFactory factory = this.storeFactory;
        if (factory == null) {
            synchronized (this) {
                factory = this.storeFactory;
                if (factory == null) {
                    factory = StoreSessions.factory(StoreConfig.from(config), dataSource);
                    this.storeFactory = factory;
                }
            }
        }
        return factory;
    }

    /** 查询多行：`List<Map>`。 */
    public List<Map<String, Object>> query(String sql) {
        return query(sql, List.of());
    }

    /** 查询多行：`List<Map>`。 */
    public List<Map<String, Object>> query(String sql, List<Object> args) {
        return withConnection(conn -> query(conn, sql, args));
    }

    /** 在**指定连接**上查询（供事务内的数据访问复用同一条连接）。 */
    public List<Map<String, Object>> query(Connection conn, String sql, List<Object> args) {
        return withStatement(conn, sql, args, ps -> {
            try (ResultSet rs = ps.executeQuery()) {
                List<Map<String, Object>> rows = new ArrayList<>();
                while (rs.next()) {
                    rows.add(row(rs));
                }
                return rows;
            }
        });
    }

    /** 查询单行；无结果返回 null。 */
    public Map<String, Object> queryOne(String sql) {
        return queryOne(sql, List.of());
    }

    /** 查询单行；无结果返回 null。 */
    public Map<String, Object> queryOne(String sql, List<Object> args) {
        List<Map<String, Object>> rows = query(sql, args);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 在指定连接上查询单行。 */
    public Map<String, Object> queryOne(Connection conn, String sql, List<Object> args) {
        List<Map<String, Object>> rows = query(conn, sql, args);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 计数（取第一列数值）；无结果返回 0。 */
    public long count(String sql) {
        return count(sql, List.of());
    }

    /** 计数（取第一列数值）；无结果返回 0。 */
    public long count(String sql, List<Object> args) {
        return withConnection(conn -> count(conn, sql, args));
    }

    /** 在指定连接上计数。 */
    public long count(Connection conn, String sql, List<Object> args) {
        return withStatement(conn, sql, args, ps -> {
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? ((Number) rs.getObject(1)).longValue() : 0L;
            }
        });
    }

    /** 执行写语句，返回受影响行数。 */
    public int execute(String sql) {
        return execute(sql, List.of());
    }

    /** 执行写语句，返回受影响行数。 */
    public int execute(String sql, List<Object> args) {
        return withConnection(conn -> execute(conn, sql, args));
    }

    /** 在指定连接上执行写语句。 */
    public int execute(Connection conn, String sql, List<Object> args) {
        return withStatement(conn, sql, args, PreparedStatement::executeUpdate);
    }

    /** 插入并返回自增主键（取不到时返回 0）。 */
    public long insert(String sql) {
        return insert(sql, List.of());
    }

    /** 插入并返回自增主键（取不到时返回 0）。 */
    public long insert(String sql, List<Object> args) {
        return withConnection(conn -> insert(conn, sql, args));
    }

    /** 在指定连接上插入并返回自增主键。 */
    public long insert(Connection conn, String sql, List<Object> args) {
        // 必须显式声明 RETURN_GENERATED_KEYS：MySQL 下不声明，执行后再取 generatedKeys 会抛异常
        // （SQLite 宽容，故此前测试没暴露——切到 MySQL 部署时插入全部失败）。
        try (PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            bind(ps, args);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (!keys.next()) {
                    return 0L;   // 表无自增列（如 sys_config 的 config_key 主键）
                }
                Object key = keys.getObject(1);
                // H2 对无自增列的表会给非数值（String），MySQL 直接空结果——都不是「取到 id」，按 0 处理
                return key instanceof Number number ? number.longValue() : 0L;
            }
        } catch (SQLException ex) {
            throw new IllegalStateException(ex.getMessage(), ex);
        }
    }

    /**
     * 逐条执行 SQL 脚本（内核建表脚本与插件自带 DDL 共用）。
     *
     * <p>去掉以 `--` 开头的整行注释，再按分号切分——够用即可，不引入 SQL 解析器。</p>
     *
     * @param sql 脚本内容
     * @return 实际执行的语句条数
     */
    public int runScript(String sql) {
        String content = Arrays.stream((sql == null ? "" : sql).split("\r?\n"))
                .filter(line -> !line.trim().startsWith("--"))
                .collect(Collectors.joining("\n"));
        int executed = 0;
        for (String raw : content.split(";")) {
            String statement = raw.trim();
            if (!statement.isEmpty()) {
                execute(statement);
                executed++;
            }
        }
        return executed;
    }

    /** 显式事务：回调内抛错则整体回滚。 */
    public <T> T transaction(ConnectionCallback<T> body) {
        return withConnection(conn -> {
            boolean old;
            try {
                old = conn.getAutoCommit();
                conn.setAutoCommit(false);
            } catch (SQLException ex) {
                throw new IllegalStateException(ex.getMessage(), ex);
            }
            try {
                T result = body.apply(conn);
                conn.commit();
                return result;
            } catch (Throwable ex) {
                try {
                    conn.rollback();
                } catch (SQLException ignored) {
                    // 回滚失败无力回天，保留原始异常
                }
                throw ex;
            } finally {
                try {
                    conn.setAutoCommit(old);
                } catch (SQLException ignored) {
                    // 归还连接前后的标志位恢复失败不致命
                }
            }
        });
    }

    /** 借一条池连接执行回调，用完归还（`DataAccess` 在无事务时用它）。 */
    public <T> T withConnection(ConnectionCallback<T> body) {
        try (Connection conn = dataSource.getConnection()) {
            return body.apply(conn);
        } catch (RuntimeException | Error ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException(ex.getMessage(), ex);
        }
    }

    private static <T> T withStatement(Connection conn, String sql, List<Object> args, StatementCallback<T> body) {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            bind(ps, args);
            return body.apply(ps);
        } catch (RuntimeException | Error ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException(ex.getMessage(), ex);
        }
    }

    /** 绑定参数（null 安全）。 */
    private static void bind(PreparedStatement ps, List<Object> args) throws SQLException {
        if (args == null) {
            return;
        }
        for (int i = 0; i < args.size(); i++) {
            ps.setObject(i + 1, args.get(i));
        }
    }

    /** 结果集当前行 → `Map`（列标签 → 值）。 */
    private static Map<String, Object> row(ResultSet rs) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 1; i <= meta.getColumnCount(); i++) {
            map.put(meta.getColumnLabel(i), rs.getObject(i));
        }
        return map;
    }

    @Override
    public void close() {
        dataSource.close();
    }
}
