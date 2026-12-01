package cn.hermitix.pmp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

class H2MigrationTest {
    @Test
    void emptyDatabaseInitializesV1Schema() throws SQLException {
        String url = "jdbc:h2:mem:base05-empty;DB_CLOSE_DELAY=-1";
        Flyway flyway = Flyway.configure()
                .dataSource(url, "sa", "")
                .locations("classpath:db/migration")
                .target("1")
                .cleanDisabled(true)
                .load();

        assertEquals(1, flyway.migrate().migrationsExecuted);
        try (Connection connection = DriverManager.getConnection(url, "sa", "")) {
            assertEquals(List.of("CREATED_AT", "ID", "PROBE_KEY"), columns(connection));
        }
        assertEquals(0, flyway.migrate().migrationsExecuted);
    }

    @Test
    void upgradeFromV1PreservesExistingData() throws SQLException {
        String url = "jdbc:h2:mem:base05-upgrade;DB_CLOSE_DELAY=-1";
        Flyway v1 = Flyway.configure()
                .dataSource(url, "sa", "")
                .locations("classpath:db/migration")
                .target("1")
                .cleanDisabled(true)
                .load();
        assertEquals(1, v1.migrate().migrationsExecuted);
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
                Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO platform_migration_probe (id, probe_key) VALUES (1, 'preserved')");
        }

        Flyway latest = Flyway.configure()
                .dataSource(url, "sa", "")
                .locations("classpath:db/migration")
                .cleanDisabled(true)
                .load();
        assertEquals(1, latest.migrate().migrationsExecuted);
        try (Connection connection = DriverManager.getConnection(url, "sa", "")) {
            assertEquals(List.of("CREATED_AT", "DETAILS", "ID", "PROBE_KEY"), columns(connection));
            try (Statement statement = connection.createStatement();
                    ResultSet result = statement.executeQuery(
                            "SELECT details FROM platform_migration_probe WHERE id = 1")) {
                result.next();
                assertNull(result.getString(1));
            }
        }
    }

    private List<String> columns(Connection connection) throws SQLException {
        List<String> columns = new ArrayList<>();
        try (Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery(
                        "SELECT column_name FROM information_schema.columns "
                                + "WHERE table_name = 'PLATFORM_MIGRATION_PROBE' ORDER BY column_name")) {
            while (result.next()) {
                columns.add(result.getString(1).toUpperCase());
            }
        }
        return columns;
    }
}
