package cn.hermitix.pmp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.testcontainers.mysql.MySQLContainer;

@Tag("mysql")
class MySqlMigrationTest {
    @Test
    void h2AndMysqlSchemasAndUniqueConstraintConverge() throws SQLException {
        String h2Url = "jdbc:h2:mem:base05-parity;DB_CLOSE_DELAY=-1";
        assertEquals(2, migrate(h2Url, "sa", ""));
        try (MySQLContainer mysql = new MySQLContainer("mysql:8.4")
                .withDatabaseName("hermitix_parity")
                .withUsername("hermitix")
                .withPassword("test-only")) {
            mysql.start();
            assertEquals(2, migrate(mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword()));

            try (Connection h2 = DriverManager.getConnection(h2Url, "sa", "");
                    Connection my = DriverManager.getConnection(
                            mysql.getJdbcUrl(), mysql.getUsername(), mysql.getPassword())) {
                List<String> expected = List.of("CREATED_AT", "DETAILS", "ID", "PROBE_KEY");
                assertEquals(expected, columns(h2));
                assertEquals(expected, columns(my));
                assertUniqueConstraint(h2);
                assertUniqueConstraint(my);
            }
        }
    }

    private int migrate(String url, String username, String password) {
        return Flyway.configure()
                .dataSource(url, username, password)
                .locations("classpath:db/migration")
                .cleanDisabled(true)
                .load()
                .migrate()
                .migrationsExecuted;
    }

    private List<String> columns(Connection connection) throws SQLException {
        List<String> columns = new ArrayList<>();
        try (Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery(
                        "SELECT column_name FROM information_schema.columns "
                                + "WHERE UPPER(table_name) = 'PLATFORM_MIGRATION_PROBE' ORDER BY column_name")) {
            while (result.next()) {
                columns.add(result.getString(1).toUpperCase());
            }
        }
        return columns;
    }

    private void assertUniqueConstraint(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO platform_migration_probe (id, probe_key) VALUES (1, 'unique-key')");
            assertThrows(SQLException.class, () -> statement.executeUpdate(
                    "INSERT INTO platform_migration_probe (id, probe_key) VALUES (2, 'unique-key')"));
        }
    }
}
