package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.spi.RowData;
import com.bb_docs.hermitix.seed.spi.SinkContext;
import com.bb_docs.hermitix.seed.spi.model.Value;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JdbcSinkTest {

    private static final String URL = "jdbc:h2:mem:hermitix-seed_jdbc;DB_CLOSE_DELAY=-1";

    /** JdbcSink 不落文件，target 仅占位。 */
    private record Ctx(Path target, Charset encoding, Map<String, Object> options) implements SinkContext {
    }

    private static Connection connect() throws Exception {
        return DriverManager.getConnection(URL, "sa", "");
    }

    private static void createTable() throws Exception {
        try (Connection connection = connect();
             var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS t");
            statement.execute("CREATE TABLE t (id BIGINT, amt DECIMAL(12,2), name VARCHAR(20))");
        }
    }

    private static RowData row(long index) {
        return new RowData("t", index, index, List.of(
                new RowData.NamedValue("id", Value.ofInt(index + 1)),
                new RowData.NamedValue("amt", Value.ofDecimal(new BigDecimal((index + 10) + ".50"))),
                new RowData.NamedValue("name", Value.of("名称" + index))));
    }

    @Test
    void insertsRowsInBatches() throws Exception {
        createTable();
        JdbcSink sink = new JdbcSink();
        sink.open(new Ctx(null, StandardCharsets.UTF_8, Map.of(
                "url", URL, "user", "sa", "password", "",
                "driver", "org.h2.Driver", "table", "t", "batchSize", 2)));
        for (int i = 0; i < 5; i++) {
            sink.write(row(i));
        }
        sink.close();

        try (Connection connection = connect();
             var statement = connection.createStatement()) {
            try (ResultSet count = statement.executeQuery("SELECT COUNT(*) FROM t")) {
                count.next();
                assertEquals(5, count.getInt(1), "5 行应全部写入（含最后不足一批的 1 行）");
            }
            try (ResultSet one = statement.executeQuery("SELECT name, amt FROM t WHERE id = 3")) {
                one.next();
                assertEquals("名称2", one.getString(1));
                assertEquals(new BigDecimal("12.50"), one.getBigDecimal(2), "小数应按类型写入");
            }
        }
    }

    @Test
    void mapsFieldNamesToColumnNames() throws Exception {
        try (Connection connection = connect();
             var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS t2");
            statement.execute("CREATE TABLE t2 (ORDER_NO VARCHAR(20), AMOUNT DECIMAL(12,2))");
        }

        JdbcSink sink = new JdbcSink();
        sink.open(new Ctx(null, StandardCharsets.UTF_8, Map.of(
                "url", URL, "user", "sa", "password", "", "table", "t2",
                "columns", List.of(
                        Map.of("field", "orderNo", "column", "ORDER_NO"),
                        Map.of("field", "amount", "column", "AMOUNT")))));
        sink.write(new RowData("t", 0, 0, List.of(
                new RowData.NamedValue("orderNo", Value.of("OD0001")),
                new RowData.NamedValue("amount", Value.ofDecimal(new BigDecimal("12.34"))))));
        sink.close();

        try (Connection connection = connect();
             var statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT ORDER_NO, AMOUNT FROM t2")) {
            result.next();
            assertEquals("OD0001", result.getString(1), "字段 orderNo 应写入列 ORDER_NO");
            assertEquals(new BigDecimal("12.34"), result.getBigDecimal(2));
        }
    }

    @Test
    void oracleDialectFoldsTableAndColumnNames() throws Exception {
        try (Connection connection = connect();
             var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS ORACLE_T");
            statement.execute("CREATE TABLE ORACLE_T (ORDER_NO VARCHAR(20))");
        }

        JdbcSink sink = new JdbcSink();
        sink.open(new Ctx(null, StandardCharsets.UTF_8, Map.of(
                "url", URL, "user", "sa", "password", "",
                // 这里只用 Oracle 方言验证标识符折叠，实际连的是 H2，故显式覆盖驱动
                "driver", "org.h2.Driver",
                "table", "oracle_t", "dialect", "oracle",
                "columns", List.of(Map.of("field", "orderNo", "column", "order_no")))));
        sink.write(new RowData("t", 0, 0, List.of(
                new RowData.NamedValue("orderNo", Value.of("OD1")))));
        sink.close();

        try (Connection connection = connect();
             var statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT ORDER_NO FROM ORACLE_T")) {
            result.next();
            assertEquals("OD1", result.getString(1), "表名与列名都应按 Oracle 方言折叠为大写");
        }
    }

    @Test
    void truncateClearsTableBeforeInsert() throws Exception {
        createTable();
        JdbcSink first = new JdbcSink();
        first.open(new Ctx(null, StandardCharsets.UTF_8, Map.of(
                "url", URL, "user", "sa", "password", "", "table", "t")));
        first.write(row(0));
        first.close();

        JdbcSink second = new JdbcSink();
        second.open(new Ctx(null, StandardCharsets.UTF_8, Map.of(
                "url", URL, "user", "sa", "password", "", "table", "t", "clear", "truncate")));
        second.write(row(1));
        second.close();

        try (Connection connection = connect();
             var statement = connection.createStatement();
             ResultSet count = statement.executeQuery("SELECT COUNT(*) FROM t")) {
            count.next();
            assertEquals(1, count.getInt(1), "truncate 后应只剩本次的 1 行");
        }
    }

    /** createTable：表不存在时按首行类型建表，然后正常写入。 */
    @Test
    void createsMissingTableFromFirstRowTypes() throws Exception {
        try (Connection connection = connect();
             var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS auto_made");
        }

        JdbcSink sink = new JdbcSink();
        sink.open(new Ctx(null, StandardCharsets.UTF_8, Map.of(
                "url", URL, "user", "sa", "password", "",
                "driver", "org.h2.Driver", "table", "auto_made", "createTable", true)));
        sink.write(row(0));
        sink.write(row(1));
        sink.close();

        try (Connection connection = connect();
             var statement = connection.createStatement()) {
            try (ResultSet count = statement.executeQuery("SELECT COUNT(*) FROM auto_made")) {
                count.next();
                assertEquals(2, count.getInt(1));
            }
            // 建出来的列类型应来自值的类型：id=BIGINT、amt=DECIMAL、name=VARCHAR
            try (ResultSet meta = connection.getMetaData().getColumns(
                    null, null, "AUTO_MADE", null)) {
                assertEquals("BIGINT", typeOf(meta, "ID"));
                assertEquals("DECIMAL", typeOf(meta, "AMT"));
                assertEquals("CHARACTER VARYING", typeOf(meta, "NAME"));
            }
        }
    }

    /** 表已存在时必须原样复用，绝不擅自改别人建好的结构。 */
    @Test
    void keepsExistingTableStructure() throws Exception {
        try (Connection connection = connect();
             var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS keep_me");
            statement.execute("CREATE TABLE keep_me (id BIGINT, extra VARCHAR(9))");
        }

        JdbcSink sink = new JdbcSink();
        sink.open(new Ctx(null, StandardCharsets.UTF_8, Map.of(
                "url", URL, "user", "sa", "password", "",
                "driver", "org.h2.Driver", "table", "keep_me", "createTable", true,
                // 只给 id：若擅自重建表，extra 列就会消失
                "columns", List.of(Map.of("field", "id", "column", "id")))));
        sink.write(new RowData("t", 0, 0, List.of(
                new RowData.NamedValue("id", Value.ofInt(1)))));
        sink.close();

        try (Connection connection = connect();
             var statement = connection.createStatement()) {
            try (ResultSet columns = connection.getMetaData().getColumns(
                    null, null, "KEEP_ME", null)) {
                List<String> names = new ArrayList<>();
                while (columns.next()) {
                    names.add(columns.getString("COLUMN_NAME"));
                }
                assertEquals(List.of("ID", "EXTRA"), names, "既有表结构不应被 createTable 改动");
            }
            try (ResultSet extra = statement.executeQuery(
                    "SELECT extra FROM keep_me WHERE id = 1")) {
                extra.next();
                assertNull(extra.getString(1), "未提供的字段应为 NULL");
            }
        }
    }


    /**
     * 自建表必须保住小数位：{@code scale: 2} 的字段不能建成无标度列。
     *
     * <p>实测（数据库反推闭环演练）：此前 columnType 恒传 {@code (null, null)}，
     * H2 落成 {@code NUMERIC(100000,0)}，金额 372.49 被**静默抹平**成 372。
     * 反推 DECIMAL(12,2) 表再 createTable，小数就没了。
     */
    @Test
    void createsDecimalColumnWithScaleFromValue() throws Exception {
        try (Connection connection = connect();
             var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS scaled_amt");
        }

        JdbcSink sink = new JdbcSink();
        sink.open(new Ctx(null, StandardCharsets.UTF_8, Map.of(
                "url", URL, "user", "sa", "password", "",
                "driver", "org.h2.Driver", "table", "scaled_amt", "createTable", true)));
        // 模拟 scale: 2 的 decimal 字段实际产出的值
        RowData first = new RowData("t", 0, 0, List.of(
                new RowData.NamedValue("amt", Value.ofDecimal(new java.math.BigDecimal("372.49")))));
        sink.write(first);
        sink.close();

        try (Connection connection = connect();
             var statement = connection.createStatement()) {
            try (ResultSet meta = connection.getMetaData().getColumns(
                    null, null, "SCALED_AMT", null)) {
                assertEquals(2, scaleOf(meta, "AMT"), "小数位必须是 2，否则金额被抹成整数");
            }
            try (ResultSet one = statement.executeQuery("SELECT amt FROM scaled_amt")) {
                one.next();
                assertEquals(new java.math.BigDecimal("372.49"), one.getBigDecimal(1),
                        "小数必须原样入库，不能被无标度列吃掉");
            }
        }
    }

    /**
     * 日期字段必须建成真正的日期列，而不是 VARCHAR。
     *
     * <p>此前 DateGenerator 产出的是**格式化字符串**（FieldType.DATE 从未有生产者），
     * 所以自建表建出 VARCHAR、JDBC 走 setString。反推 DATE 列后入库的就不是日期了。
     */
    @Test
    void createsRealDateColumnForDateField() throws Exception {
        try (Connection connection = connect();
             var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS dated_col");
        }

        JdbcSink sink = new JdbcSink();
        sink.open(new Ctx(null, StandardCharsets.UTF_8, Map.of(
                "url", URL, "user", "sa", "password", "",
                "driver", "org.h2.Driver", "table", "dated_col", "createTable", true)));
        sink.write(new RowData("t", 0, 0, List.of(
                new RowData.NamedValue("created",
                        Value.ofDate(java.time.LocalDate.of(2026, 3, 5), "yyyy-MM-dd")))));
        sink.close();

        try (Connection connection = connect();
             var statement = connection.createStatement()) {
            try (ResultSet meta = connection.getMetaData().getColumns(
                    null, null, "DATED_COL", null)) {
                assertEquals("DATE", typeOf(meta, "CREATED"), "日期字段应建成 DATE 列");
            }
        }
    }

    private static int scaleOf(ResultSet meta, String column) throws Exception {
        while (meta.next()) {
            if (column.equalsIgnoreCase(meta.getString("COLUMN_NAME"))) {
                return meta.getInt("DECIMAL_DIGITS");
            }
        }
        return -1;
    }

    private static String typeOf(ResultSet meta, String column) throws Exception {
        while (meta.next()) {
            if (column.equalsIgnoreCase(meta.getString("COLUMN_NAME"))) {
                return meta.getString("TYPE_NAME");
            }
        }
        return null;
    }

    /**
     * {@code createTable} 与 {@code clear} 同时配时必须能跑。
     *
     * <p>实测（业务演练「订单对账」）：脚本写 {@code createTable: true, clear: "delete"}
     * 时，open() 先执行 DELETE，而表还不存在——建表要等 write() 拿到首行才能推断
     * 列类型。于是必崩：{@code Table "ORDER_INFO" not found}。
     * 「没有就建、有就清」这个最自然的组合此前完全不可用。
     *
     * <p>现改为 createTable 时跳过清表：按需建出来的表本来就是空的，没有清的必要。
     */
    @Test
    void createTableWithClearDoesNotFailOnMissingTable(@TempDir Path dir) throws Exception {
        try (Connection connection = connect();
             var statement = connection.createStatement()) {
            statement.execute("DROP TABLE IF EXISTS fresh_table");
        }

        JdbcSink sink = new JdbcSink();
        sink.open(new Ctx(null, StandardCharsets.UTF_8, Map.of(
                "url", URL, "user", "sa", "password", "",
                "driver", "org.h2.Driver", "table", "fresh_table",
                "createTable", true, "clear", "delete")));
        sink.write(new RowData("t", 0, 0, List.of(
                new RowData.NamedValue("id", Value.ofInt(1)),
                new RowData.NamedValue("amt", Value.ofDecimal(new BigDecimal("1.00"))),
                new RowData.NamedValue("name", Value.of("x")))));
        sink.close();

        try (Connection connection = connect();
             var statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM FRESH_TABLE")) {
            rs.next();
            assertEquals(1, rs.getInt(1), "建表后应写入 1 行");
        }
    }

    /**
     * 驱动不在 classpath 时必须给出**可操作**的错误，而不是 HikariCP 的裸报错。
     *
     * <p>fat jar 刻意不带任何 JDBC 驱动，首次使用者几乎一定撞上。原先只有
     * {@code Failed to load driver class ...}，用户看不出「该自己带驱动」。
     */
    @Test
    void missingDriverGivesActionableMessage() {
        JdbcSink sink = new JdbcSink();
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> sink.open(new Ctx(null, StandardCharsets.UTF_8, Map.of(
                        "url", "jdbc:h2:mem:x", "user", "sa", "password", "",
                        "table", "t", "driver", "com.example.NoSuchDriver"))));

        String msg = ex.getMessage();
        assertTrue(msg.contains("com.example.NoSuchDriver"), "应带上缺失的驱动类名");
        assertTrue(msg.contains("不内置数据库驱动"), "应说明原因：" + msg);
        assertTrue(msg.contains("classpath"), "应指出解决办法：" + msg);
    }
}
