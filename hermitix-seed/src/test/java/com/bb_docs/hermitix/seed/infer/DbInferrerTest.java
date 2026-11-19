package com.bb_docs.hermitix.seed.infer;

import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 数据库表结构反推（读 JDBC 元数据）。 */
class DbInferrerTest {

    private static final String URL = "jdbc:h2:mem:infer_db;DB_CLOSE_DELAY=-1";

    private static Connection connect() throws Exception {
        return DriverManager.getConnection(URL, "sa", "");
    }

    private static void createSchema() throws Exception {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            // 用引号保留标识符大小写，便于断言
            statement.execute("DROP TABLE IF EXISTS \"订单\"");
            statement.execute("DROP TABLE IF EXISTS \"客户\"");
            statement.execute("CREATE TABLE \"客户\" ("
                    + "\"custNo\" VARCHAR(12) NOT NULL PRIMARY KEY,"
                    + "\"name\" VARCHAR(32),"
                    + "\"age\" INT,"
                    + "\"balance\" DECIMAL(12,2),"
                    + "\"openDate\" DATE,"
                    + "\"vip\" BOOLEAN)");
            statement.execute("CREATE TABLE \"订单\" ("
                    + "\"orderNo\" VARCHAR(12) PRIMARY KEY,"
                    + "\"custNo\" VARCHAR(12),"
                    + "FOREIGN KEY (\"custNo\") REFERENCES \"客户\"(\"custNo\"))");
        }
    }

    private static Map<String, TableColumn> byName(DbInferrer.Inference inference) {
        return inference.columns().stream()
                .collect(Collectors.toMap(TableColumn::name, Function.identity()));
    }

    @Test
    void infersColumnsTypesAndPrimaryKey() throws Exception {
        createSchema();
        try (Connection connection = connect()) {
            DbInferrer.Inference inference = DbInferrer.infer(connection, "客户");

            assertEquals(6, inference.columns().size());
            assertEquals("custNo", inference.primaryKey(), "应识别主键");

            Map<String, TableColumn> columns = byName(inference);
            assertEquals("str", columns.get("custNo").generator(), "VARCHAR → str");
            assertEquals("int", columns.get("age").generator(), "INT → int");
            assertEquals("decimal", columns.get("balance").generator(), "DECIMAL → decimal");
            assertTrue(columns.get("balance").params().contains("scale: 2"), "小数位应取自元数据");
            assertEquals("date", columns.get("openDate").generator(), "DATE → date");
            assertEquals("enum", columns.get("vip").generator(), "BOOLEAN → enum(true/false)");
            assertTrue(columns.get("name").params().contains("maxLen: 32"), "长度应取自元数据");
        }
    }

    @Test
    void infersForeignKeysAndNotes() throws Exception {
        createSchema();
        try (Connection connection = connect()) {
            DbInferrer.Inference inference = DbInferrer.infer(connection, "订单");

            assertEquals("orderNo", inference.primaryKey());
            assertTrue(inference.foreignKeys().stream().anyMatch(fk -> fk.contains("客户")),
                    () -> "应识别外键：" + inference.foreignKeys());
        }
    }

    @Test
    void unknownTableFails() throws Exception {
        createSchema();
        try (Connection connection = connect()) {
            IllegalArgumentException ex = org.junit.jupiter.api.Assertions.assertThrows(
                    IllegalArgumentException.class,
                    () -> DbInferrer.infer(connection, "不存在的表"));
            assertFalse(ex.getMessage().isBlank());
        }
    }
}
