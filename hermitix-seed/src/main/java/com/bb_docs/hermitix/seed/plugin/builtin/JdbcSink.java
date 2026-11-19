package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.plugin.builtin.Dialects;
import com.bb_docs.hermitix.seed.spi.DbDialect;
import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.Sink;
import com.bb_docs.hermitix.seed.spi.SinkContext;
import com.bb_docs.hermitix.seed.spi.model.FieldType;
import com.bb_docs.hermitix.seed.spi.model.Value;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 数据库输出端（见 docs/16）：JDBC 批量插入，连接池 HikariCP。
 *
 * <p>参数：{@code url}（JDBC URL）、{@code user}、{@code passwordEnv}（**密码只从环境变量取**，
 * 不落配置）或 {@code password}、{@code driver}、{@code table}、{@code batchSize}（默认 1000）、
 * {@code clear}（{@code none}/{@code truncate}/{@code delete}）、{@code createTable}
 * （默认 {@code false}：表不存在时按首行数据的类型建表，已存在则原样复用）、
 * {@code columns}（要插入的字段，默认取首行的字段名）。
 *
 * <p>类型按值类型绑定（long/BigDecimal/date/boolean/字符串），见 docs/16 §3。
 */
public final class JdbcSink implements Sink {

    private HikariDataSource dataSource;
    private Connection connection;
    private PreparedStatement statement;
    private List<ColumnBinding> insertColumns;
    private String table;
    private DbDialect dialect;
    private long batchSize = 1000;
    private long pending;
    private boolean createTable;
    private boolean closed;

    /** 字段名 ↔ 数据库列名 的绑定（见 docs/16 §12）。 */
    private record ColumnBinding(String field, String column) {
    }

    @Override
    public String type() {
        return "jdbc";
    }

    @Override
    public void open(SinkContext ctx) {
        Map<String, Object> options = ctx.options();
        table = require(options, "table");
        String url = require(options, "url");
        batchSize = longOr(options.get("batchSize"), 1000);
        createTable = boolOr(options.get("createTable"), false);
        insertColumns = bindings(options.get("columns"));
        // 方言：显式指定优先，否则按 JDBC URL 前缀自动识别
        dialect = options.get("dialect") == null
                ? Dialects.fromUrl(url)
                : Dialects.byName(String.valueOf(options.get("dialect")));

        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(url);
        config.setMaximumPoolSize(2);
        String user = text(options.get("user"));
        if (user != null) {
            config.setUsername(user);
        }
        String password = resolvePassword(options);
        if (password != null) {
            config.setPassword(password);
        }
        String driver = text(options.get("driver"));
        if (driver == null) {
            driver = dialect.driverClass();
        }
        if (driver != null) {
            requireDriverPresent(driver);
            config.setDriverClassName(driver);
        }
        dataSource = new HikariDataSource(config);

        try {
            connection = dataSource.getConnection();
            // createTable 时**不做清表**：建表要等到 write() 拿到首行才能推断列类型，
            // 而此时若执行 DELETE 会撞上「表还不存在」。而按需建出来的表本来就是空的，
            // 没有清表的必要。表已存在的情形由 write() 里的 createTableIfMissing 原样复用，
            // 用户若要清空旧数据请去掉 createTable 再单独指定 clear。
            if (!createTable) {
                String clear = String.valueOf(options.getOrDefault("clear", "none")).toLowerCase();
                if (clear.equals("truncate")) {
                    execute(dialect.truncateSql(table));
                } else if (clear.equals("delete")) {
                    execute("DELETE FROM " + table);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("连接数据库或清表失败：" + e.getMessage(), e);
        }
    }

    @Override
    public void write(RowData row) {
        try {
            if (statement == null) {
                if (insertColumns == null) {
                    insertColumns = row.values().stream()
                            .map(nv -> new ColumnBinding(nv.name(), nv.name())).toList();
                }
                if (createTable) {
                    // 延迟到首行：此时才知道行的字段与类型（SinkContext 不提供表结构）
                    createTableIfMissing(row);
                }
                statement = connection.prepareStatement(insertSql());
            }
            for (int i = 0; i < insertColumns.size(); i++) {
                bind(statement, i + 1, row.value(insertColumns.get(i).field()));
            }
            statement.addBatch();
            if (++pending >= batchSize) {
                flush();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("写库失败（行号 " + row.rowIndex() + "）：" + e.getMessage(), e);
        }
    }

    /**
     * 按首行数据建表（见 docs/16 §10「生成 DDL（可选）」）。
     *
     * <p>只在表**不存在**时建；已存在则原样复用——绝不擅自改动别人建好的表结构。
     * 这是便利能力，不追求覆盖主键/索引/约束等库特性，需要那些请自行先建表。
     */
    private void createTableIfMissing(RowData first) throws SQLException {
        if (tableExists()) {
            return;
        }
        StringBuilder ddl = new StringBuilder("CREATE TABLE ")
                .append(dialect.identifier(table)).append(" (");
        for (int i = 0; i < insertColumns.size(); i++) {
            if (i > 0) {
                ddl.append(", ");
            }
            ColumnBinding binding = insertColumns.get(i);
            String type = columnType(dialect, first.value(binding.field()), binding.field());
            ddl.append(dialect.identifier(binding.column())).append(' ').append(type);
        }
        ddl.append(')');
        execute(ddl.toString());
    }

    /**
     * 表是否已存在。
     *
     * <p>用 {@code getTables} 的 namePattern 匹配时**必须大写**：H2 等库对未加引号的
     * 标识符按大写存储，而 namePattern 是大小写敏感的模式串。所以这里同时试
     * 原样与大写两种形态，任一命中即视为存在——宁可漏建（让用户见到明确的
     * 「表已存在」错误），也不可在表已存在时误建。
     */
    private boolean tableExists() throws SQLException {
        for (String candidate : new String[] {unqualified(table),
                unqualified(table).toUpperCase(Locale.ROOT)}) {
            try (var tables = connection.getMetaData().getTables(
                    null, null, candidate, new String[] {"TABLE"})) {
                if (tables.next()) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * 由值的类型经方言映射出列类型；映射不到就明确报错，不静默降级成字符串。
     *
     * <p>小数把值自身的 scale 传下去：否则 {@code scale: 2} 的字段会被建成无标度列
     * （H2 落成 {@code NUMERIC(100000,0)}），小数位被**静默抹平成整数**。
     * scale 是该字段的不变量，取值恒定，可以按首行定。
     *
     * <p>字符串**不**按首行长度收窄：各行的 {@code maxLen} 只是上限、实际长短不一，
     * 按首行定宽会让后面的长值直接插入失败。宽度一律交给方言默认值，
     * 需要精确宽度请自行先建表或用 columns 指定。
     */
    private static String columnType(DbDialect dialect, Value value, String field) {
        if (value == null) {
            throw new IllegalArgumentException("字段 " + field + " 在首行没有值，无法推断列类型；请显式写 columns 或先自建表");
        }
        Integer precision = null;
        Integer scale = null;
        if (value.type() == FieldType.DECIMAL && value.raw() instanceof BigDecimal decimal) {
            scale = Math.max(0, decimal.scale());
        }
        String type = dialect.columnType(value.type(), precision, scale);
        if (type == null) {
            throw new IllegalArgumentException("方言 " + dialect.name() + " 不支持为字段 "
                    + field + "（类型 " + value.type() + "）建列");
        }
        return type;
    }

    private static String unqualified(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? name : name.substring(dot + 1);
    }

    @Override
    public void flush() {
        if (pending == 0 || statement == null) {
            return;
        }
        try {
            statement.executeBatch();
            pending = 0;
        } catch (SQLException e) {
            throw new IllegalStateException("批量提交失败：" + e.getMessage(), e);
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        flush();
        try {
            if (statement != null) {
                statement.close();
            }
            if (connection != null) {
                connection.close();
            }
        } catch (SQLException e) {
            throw new IllegalStateException("关闭数据库连接失败：" + e.getMessage(), e);
        } finally {
            if (dataSource != null) {
                dataSource.close();
            }
        }
    }

    /**
     * 确认驱动类在 classpath 上；缺失时给出**可操作**的提示。
     *
     * <p>fat jar **刻意不带**任何 JDBC 驱动（不为用户用不到的库付出体积代价），
     * 所以首次使用者几乎一定会撞上「找不到驱动类」。而 HikariCP 的原始报错只有
     * {@code Failed to load driver class org.h2.Driver}，看不出「该自己带驱动」。
     */
    private static void requireDriverPresent(String driver) {
        try {
            Class.forName(driver, false, JdbcSink.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError e) {
            throw new IllegalArgumentException("找不到 JDBC 驱动类 " + driver
                    + "：hermitix-seed 不内置数据库驱动，请在 classpath 上提供对应厂商的驱动 JAR，"
                    + "或用 driver 参数指定可用的驱动类名（Maven 依赖示例：mysql → "
                    + "com.mysql:mysql-connector-j；oracle → com.oracle.database.jdbc:ojdbc11）");
        }
    }

    private void execute(String sql) throws SQLException {
        try (Statement stmt = connection.createStatement()) {
            stmt.execute(sql);
        }
    }

    private String insertSql() {
        String placeholders = String.join(", ", java.util.Collections.nCopies(insertColumns.size(), "?"));
        List<String> names = new ArrayList<>(insertColumns.size());
        for (ColumnBinding binding : insertColumns) {
            names.add(dialect.identifier(binding.column()));
        }
        return "INSERT INTO " + dialect.identifier(table) + " ("
                + String.join(", ", names) + ") VALUES (" + placeholders + ")";
    }

    private static void bind(PreparedStatement statement, int index, Value value) throws SQLException {
        if (value == null || value.isNull()) {
            statement.setNull(index, Types.NULL);
            return;
        }
        if (value.raw() instanceof Long number) {
            statement.setLong(index, number);
        } else if (value.raw() instanceof BigDecimal decimal) {
            statement.setBigDecimal(index, decimal);
        } else if (value.type() == FieldType.DATE && value.raw() instanceof LocalDate date) {
            statement.setDate(index, java.sql.Date.valueOf(date));
        } else if (value.raw() instanceof Boolean bool) {
            statement.setBoolean(index, bool);
        } else {
            statement.setString(index, value.asText());
        }
    }

    private static String resolvePassword(Map<String, Object> options) {
        String env = text(options.get("passwordEnv"));
        if (env != null) {
            return System.getenv(env);
        }
        return text(options.get("password"));
    }

    private static String require(Map<String, Object> options, String key) {
        String value = text(options.get(key));
        if (value == null) {
            throw new IllegalArgumentException("jdbc 输出端缺少参数：" + key);
        }
        return value;
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static long longOr(Object v, long def) {
        if (v == null) {
            return def;
        }
        return v instanceof Number n ? n.longValue() : Long.parseLong(String.valueOf(v).trim());
    }

    private static boolean boolOr(Object v, boolean def) {
        return v == null ? def : Boolean.parseBoolean(String.valueOf(v).trim());
    }

    /**
     * 解析插入列。元素可为：
     * <ul>
     *   <li>字段名字符串（字段名兼作列名）；</li>
     *   <li>映射 {@code [field: "orderNo", column: "ORDER_NO"]}——字段名与列名不同时用。</li>
     * </ul>
     */
    private static List<ColumnBinding> bindings(Object v) {
        if (!(v instanceof List<?> list)) {
            return null;
        }
        List<ColumnBinding> out = new ArrayList<>(list.size());
        for (Object item : list) {
            if (item instanceof Map<?, ?> map) {
                String field = text(map.get("field"));
                if (field == null) {
                    throw new IllegalArgumentException("columns 映射缺少 field：" + map);
                }
                String column = text(map.get("column"));
                out.add(new ColumnBinding(field, column == null ? field : column));
            } else {
                String name = String.valueOf(item);
                out.add(new ColumnBinding(name, name));
            }
        }
        return out;
    }
}
